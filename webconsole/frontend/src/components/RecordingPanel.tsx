/*
 * Copyright 2026 agwlvssainokuni
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

import { useEffect, useRef, useState } from 'react'
import { firstCallLabel, formatStarted, isFailedStatus, isReplaced, recordNo } from '../recording'
import type { OpMessage, ScriptShape } from './OpStatus'
import type { ApiResult, ListedRecord, NewStub, ProposedForm, RecordDetail, RecordScript, ReplayPlan, ReplayStub, ScriptForm } from '../types'
import { reveal } from '../reveal'
import { openId, useRecording } from '../useRecording'
import { Button } from './Button'
import { ComparisonView } from './ComparisonView'
import { FailureView, failureSummary } from './FailureView'
import { OpStatus } from './OpStatus'
import { RecordCalls } from './RecordCalls'
import { ReplayStubs } from './ReplayStubs'
import type { ScriptOps } from './ScriptButton'

interface Props {
  /** 記録のタブが選ばれている。初めて true になったときから API を呼ぶ。 */
  active: boolean
  /** 対象を選んでスタブのタブを開く。shapes があれば、先頭の形で名前と戻り値のスクリプトも置き換える(登録はしない)。 */
  onPrepareStub: (className: string, method: string, shapes?: ScriptShape[]) => void
  /** スタブをまとめて登録する。進み具合と結果の文言は、setMessage に渡す。 */
  onRegisterStubs: (stubs: NewStub[], setMessage: (m: OpMessage) => void) => void
  /** スタブの登録や解除の最中か。 */
  stubBusy: boolean
}

/** 形そのものの説明。注意(warnings)ではなく、いつでも正しいこと。 */
const FORM_TEXT: Record<ScriptForm, string> = {
  CONDITIONAL: '条件に合う引数のときだけこの結果を返し、ほかの引数では次のスタブか元の処理へ進みます。',
  UNCONDITIONAL: '',
}

/**
 * 記録から作ったスクリプトを入れたあとに、スタブのタブへ示す文言。形の説明と、応答の warnings をつなぐ。
 * notes はスクリプトの先頭のコメントにもあるので、並べない。
 */
function scriptMessage(f: ProposedForm): OpMessage {
  const text = FORM_TEXT[f.form] + f.warnings.map((w) => `${w}。`).join('')
  return f.notes.length === 0
    ? { kind: f.warnings.length > 0 ? 'warn' : 'ok', text: `記録と同じ結果になることを確かめたスクリプトを入れました。${text}「登録」を押すと効きます。` }
    : { kind: 'warn', text: `作ったスクリプトには注意があります。${text}先頭のコメントを確かめ、必要なら直してから登録してください。` }
}

/** 取消しのスタブは、形が1つ(選択は出ない)。 */
const rollbackShape = (script: string, message: OpMessage): ScriptShape[] => [{ id: 'UNCONDITIONAL', name: '', script, message }]

/** 取消しのスタブを用意したときの説明。外部への作用は取り消せないことを知らせる。 */
const ROLLBACK_MESSAGE: OpMessage = {
  kind: 'warn',
  text: '更新だけを取り消すスクリプトを入れました。決済やメールの送信のような、データベースの外への作用は取り消せないので、別に差し替えてください。「登録」を押すと効きます。',
}

/** 同じく、トランザクションがメソッドの中で始まるとき。 */
const ROLLBACK_INSIDE_MESSAGE: OpMessage = {
  kind: 'warn',
  text: '更新だけを取り消すスクリプトを入れました。メソッドの中で始まるトランザクションを、外側の1つにまとめて取り消します。確定をきっかけに動く処理(監査の記録など)は動きません。決済やメールの送信のような、データベースの外への作用は取り消せないので、別に差し替えてください。「登録」を押すと効きます。',
}

const shapeOf = (f: ProposedForm): ScriptShape => ({ id: f.form, name: f.name ?? '', script: f.script, message: scriptMessage(f) })

/** 作ったスクリプトを入れる。選べる形は応答の順に並べ、先頭を入れる。 */
function applyScript(s: RecordScript, prepare: Props['onPrepareStub']) {
  prepare(s.className, s.method, s.forms.map(shapeOf))
}

/** 失敗を待たずにスタブを作れる、成功した記録か。 */
const isSuccess = (d: RecordDetail) => !isFailedStatus(d.status) && !d.exception

function RecordItem({
  r,
  rec,
}: {
  r: ListedRecord
  rec: ReturnType<typeof useRecording>
}) {
  const label = `${recordNo(r.id)} ${r.request}`
  const open = openId(rec.detail) === r.id
  return (
    <li className={rec.baseId === r.id || rec.targetId === r.id ? 'selected' : undefined}>
      <div className="rec-main">
        <div className="rec-head">
          <span className="mono wrap rec-request">{r.request}</span>
          {r.firstCall && (
            <span className="mono muted rec-first-call" title={firstCallLabel(r.firstCall)}>
              {firstCallLabel(r.firstCall, true)}
            </span>
          )}
        </div>
        <span className="rec-meta">
          <span className={`badge ${isFailedStatus(r.status) ? 'ng' : 'ok'}`}>{r.status}</span>
          {isReplaced(r) && <span className="badge warn">スタブで差し替え</span>}
          {r.rolledBack && <span className="badge warn">更新を取り消し</span>}
          <span className="muted">{formatStarted(r.startedAt)}</span>
          <span className="muted">呼出し {r.callCount} 件</span>
          <span className="muted mono">{recordNo(r.id)}</span>
        </span>
      </div>
      <div className="rec-pick">
        <label className="pick">
          <input
            type="radio"
            name="rec-base"
            checked={rec.baseId === r.id}
            onChange={() => rec.selectBase(r.id)}
            aria-label={`基準にする: ${label}`}
          />
          基準
        </label>
        <label className="pick">
          <input
            type="radio"
            name="rec-target"
            checked={rec.targetId === r.id}
            onChange={() => rec.selectTarget(r.id)}
            aria-label={`比較先にする: ${label}`}
          />
          比較先
        </label>
        <Button
          className="small"
          onClick={() => void rec.toggleDetail(r.id)}
          aria-expanded={open}
          aria-label={`内容: ${label}`}
        >
          内容
        </Button>
      </div>
    </li>
  )
}

export function RecordingPanel({ active, onPrepareStub, onRegisterStubs, stubBusy }: Props) {
  const rec = useRecording(active)
  const [confirming, setConfirming] = useState(false)
  const { status, records } = rec
  const baseReplaced = !!records?.find((r) => r.id === rec.baseId && isReplaced(r))
  // 比べたあとに、新しい記録が増えるか選び直して、組が替わった。前の結果を、いまの組のものと見間違えやすい。
  const done = rec.comparison.kind === 'done' ? rec.comparison : null
  const compared = done && done.comparison
  const stale = compared !== null && (compared.base !== rec.baseId || compared.target !== rec.targetId)
  const msgEl = useRef<HTMLDivElement>(null)
  const comparisonEl = useRef<HTMLDivElement>(null)
  const detailEl = useRef<HTMLElement>(null)
  const compareEl = useRef<HTMLButtonElement>(null)

  // 比べた結果と開いた内容は、出たときに見える位置へ寄せる。結果の状態が替わったときだけ動く
  // (自動の取り直しや、タブを移って戻っただけでは動かない)。待つ間に別のタブへ移っていたら動かさない。
  useEffect(() => {
    if (active && (rec.comparison.kind === 'done' || rec.comparison.kind === 'failed')) reveal(comparisonEl.current)
  }, [rec.comparison])
  useEffect(() => {
    if (active && (rec.detail.kind === 'done' || rec.detail.kind === 'failed')) reveal(detailEl.current)
  }, [rec.detail])
  // 前の記録の表示を閉じた理由(warn はこれだけ)。閉じた分だけ画面が縮むので、見えないと、急に消えたように見える。
  useEffect(() => {
    if (active && rec.msg.kind === 'warn') reveal(msgEl.current)
  }, [rec.msg])
  const script: ScriptOps = {
    state: rec.script,
    run: (key, id, call, target) => {
      void rec.makeScript(key, id, call, target, (s) => applyScript(s, onPrepareStub))
    },
  }

  const stubs = (plan: ReplayPlan, compared: boolean) => (
    <ReplayStubs
      plan={plan}
      compared={compared}
      stale={compared && stale}
      busy={stubBusy}
      onRegister={onRegisterStubs}
      onEdit={(s: ReplayStub) => onPrepareStub(s.className, s.method, [shapeOf(s)])}
    />
  )
  /** 比べた結果の上に出すもの。原因が記録した呼出しの外にありそうなときと、勧めるものがないときは出さない。 */
  const together = (plan: ApiResult<ReplayPlan>, outsideCalls: boolean) =>
    !outsideCalls && plan.ok && plan.data.stubs.some((s) => s.recommended) ? stubs(plan.data, true) : null

  let body
  if (status.kind === 'idle' || status.kind === 'loading') {
    body = <p className="muted">読込み中…</p>
  } else if (status.kind === 'failed') {
    body = (
      <>
        <FailureView failure={status.failure} />
        <div className="actions bar">
          <Button onClick={rec.retry}>取り直す</Button>
        </div>
      </>
    )
  } else {
    const enabled = status.enabled
    const list = records ?? []
    body = (
      <>
        <div className="rec-state">
          <span className={`badge ${enabled ? 'ok' : 'off'}`}>{enabled ? '記録中' : '記録していません'}</span>
          <Button
            className={enabled ? undefined : 'primary'}
            onClick={() => void rec.setEnabled(!enabled)}
            disabled={rec.busy}
          >
            {enabled ? '記録を止める' : '記録を始める'}
          </Button>
        </div>
        <p className="hint">
          対象アプリへのリクエストごとに、アスペクトの範囲のメソッドだけを記録します。引数と戻り値の要約と、スクリプトを作るための戻り値の写しが、対象アプリのメモリに残ります(新しい100件まで。止めても消えません)。
          {!enabled && '「自動で更新」は、記録中だけ働きます。'}
        </p>
        <p className="hint">
          {status.masked.length > 0 ? (
            <>
              パスワードなどの値(名前に {status.masked.join('、')} を含むもの)は隠して、<span className="mono">***(a1b2c3)</span> のように示します。かっこの中が同じなら、同じ値です。
            </>
          ) : (
            'パスワードなどの値も、隠さずに残します(対象アプリの sidedoor.recording.mask が空です)。'
          )}
        </p>
        <div ref={msgEl}>
          <OpStatus message={rec.msg} />
        </div>

        <section className="rec-list-section" aria-label="記録の一覧">
          <div className="card-head">
            <h2>記録の一覧</h2>
            <div className="actions">
              <label className="pick">
                <input type="checkbox" checked={rec.auto} onChange={(e) => rec.setAuto(e.target.checked)} />
                自動で更新
              </label>
              <Button onClick={() => void rec.reloadList()}>再読込み</Button>
              <Button className="danger" onClick={() => setConfirming(true)} disabled={rec.busy || list.length === 0}>
                全消去
              </Button>
            </div>
          </div>

          {confirming && (
            <div className="confirm" role="group" aria-label="全消去の確認">
              <p>記録 {list.length} 件をすべて消去します。よろしいですか。</p>
              <div className="actions">
                <Button
                  className="danger solid"
                  disabled={rec.busy}
                  onClick={() => {
                    setConfirming(false)
                    void rec.clearAll()
                  }}
                >
                  すべて消去する
                </Button>
                <Button onClick={() => setConfirming(false)}>やめる</Button>
              </div>
            </div>
          )}

          {rec.listFailure && <FailureView failure={rec.listFailure} />}
          {!rec.listFailure && records === null && <p className="muted">読込み中…</p>}
          {!rec.listFailure && records !== null && list.length === 0 && (
            <p className="muted">
              記録した呼出しがありません。記録を始めて、対象アプリへリクエストを送ってください。
            </p>
          )}

          {list.length > 0 && (
            <>
              <p className="hint">
                {rec.usingSuggestion
                  ? '同じリクエストの成功(基準)と失敗(比較先)を選んであります。ほかの記録も選べます。'
                  : `基準: 成功した1回目を選びます。比較先: 失敗した2回目を選びます。${
                      rec.picked
                        ? '手で選んだ記録は、一覧が更新されても変わりません。'
                        : '同じリクエストの成功と失敗があれば、自動で選びます。'
                    }`}
              </p>
              <ul className="rec-list">
                {list.map((r) => (
                  <RecordItem key={r.id} r={r} rec={rec} />
                ))}
              </ul>
            </>
          )}

          <div className="actions bar">
            <Button
              ref={compareEl}
              className="primary"
              onClick={() => void rec.compare()}
              disabled={!rec.canCompare || rec.comparison.kind === 'running'}
            >
              比べる
            </Button>
            {rec.canResuggest && (
              <Button
                onClick={() => {
                  rec.resuggest()
                  compareEl.current?.focus() // このボタンは消えるので、フォーカスを残す
                }}
              >
                自動で選び直す
              </Button>
            )}
            {rec.canCompare && rec.comparison.kind !== 'running' && (
              <span className="muted">
                基準 {recordNo(rec.baseId!)} と比較先 {recordNo(rec.targetId!)} を比べます。
                {baseReplaced && '基準に、スタブで差し替えた結果があります。'}
              </span>
            )}
            {!rec.canCompare && <span className="muted">基準と比較先に、違う記録を1件ずつ選ぶと比べられます。</span>}
            {rec.comparison.kind === 'running' && <span className="muted">比べています…</span>}
          </div>
        </section>

        <div ref={comparisonEl}>
          <div role="status" aria-live="polite">
            {rec.comparison.kind === 'failed' && <FailureView failure={rec.comparison.failure} />}
            {compared && stale && (
              <p className="notice warn">
                この結果は、前に比べた {recordNo(compared.base)} と {recordNo(compared.target)} のものです。
                {rec.canCompare
                  ? `いま選んでいるのは ${recordNo(rec.baseId!)} と ${recordNo(rec.targetId!)} です。`
                  : 'いまは、比べる2件を選んでいません。'}
              </p>
            )}
            {done && !done.plan.ok && (
              <p className="hint">まとめて登録するスタブを用意できませんでした({failureSummary(done.plan.failure)})。</p>
            )}
          </div>
          {done && (
            <ComparisonView
              comparison={done.comparison}
              stale={stale}
              together={together(done.plan, !!done.comparison.outsideCalls)}
              script={script}
              onPrepare={(c, m) => onPrepareStub(c, m)}
              onPrepareRollback={(p) =>
                onPrepareStub(p.className, p.method, rollbackShape(p.script, p.transactionInside ? ROLLBACK_INSIDE_MESSAGE : ROLLBACK_MESSAGE))
              }
            />
          )}
        </div>

        {rec.detail.kind !== 'idle' && (
          <section className="rec-detail" aria-label="記録の内容" ref={detailEl}>
            <div className="card-head">
              <h2>記録の内容</h2>
              <Button className="small" onClick={() => void rec.toggleDetail(openId(rec.detail)!)}>閉じる</Button>
            </div>
            {rec.detail.kind === 'loading' && <p className="muted">読込み中…</p>}
            {rec.detail.kind === 'failed' && <FailureView failure={rec.detail.failure} />}
            {rec.detail.kind === 'done' && (
              <>
                <p>
                  <span className="mono wrap">{rec.detail.detail.request}</span>{' '}
                  <span className={`badge ${isFailedStatus(rec.detail.detail.status) ? 'ng' : 'ok'}`}>{rec.detail.detail.status}</span>
                </p>
                {isSuccess(rec.detail.detail) && (
                  <>
                    <div className="actions bar">
                      <Button onClick={() => void rec.makePlan(openId(rec.detail)!)} disabled={rec.plan.kind === 'loading'}>
                        この記録をまとめてスタブにする
                      </Button>
                      {rec.plan.kind === 'loading' && <span className="muted" role="status">スクリプトを作っています…</span>}
                    </div>
                    {rec.plan.kind === 'failed' && (
                      <div role="alert">
                        <FailureView failure={rec.plan.failure} />
                      </div>
                    )}
                    {rec.plan.kind === 'done' && stubs(rec.plan.plan, false)}
                  </>
                )}
                <RecordCalls detail={rec.detail.detail} script={script} onPrepare={(c, m) => onPrepareStub(c, m)} />
              </>
            )}
          </section>
        )}
      </>
    )
  }

  return (
    <div className="recording">
      {body}
    </div>
  )
}
