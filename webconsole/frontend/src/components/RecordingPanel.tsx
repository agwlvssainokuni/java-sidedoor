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
import { firstCallLabel, formatStarted, isFailedStatus, isReplaced, losesIdentifyingArguments, pairWarnings, ROLLBACK_INSIDE_SCRIPT, ROLLBACK_SCRIPT } from '../recording'
import type { OpMessage, ScriptShape, ScriptShapeId } from './OpStatus'
import type { RecordScript, RecordSummary } from '../types'
import { reveal } from '../reveal'
import { openId, useRecording } from '../useRecording'
import { Button } from './Button'
import { ComparisonView } from './ComparisonView'
import { FailureView } from './FailureView'
import { OpStatus } from './OpStatus'
import { RecordCalls } from './RecordCalls'
import type { ScriptOps } from './ScriptButton'

interface Props {
  /** 記録のタブが選ばれている。初めて true になったときから API を呼ぶ。 */
  active: boolean
  /** 対象を選んでスタブのタブを開く。script があれば戻り値のスクリプトも置き換える(登録はしない)。 */
  onPrepareStub: (className: string, method: string, script?: string, message?: OpMessage, shapes?: ScriptShape[]) => void
}

/**
 * 記録から作ったスクリプトを入れたあとに、スタブのタブへ示す文言。notes はスクリプトの先頭のコメントにもあるので、並べない。
 *
 * widened は、別の処理と見分けるための引数が条件から外れているか。いつも返す形では、もともと引数を見ないので触れない。
 */
function scriptMessage(s: RecordScript, id: ScriptShapeId, notes: string[], widened: boolean): OpMessage {
  // 引数のないメソッドは、形を分ける意味がないので触れない。
  const always = id === 'unconditional' && s.conditional !== undefined && !s.method.endsWith('()')
  const replaces = id !== 'combined' && s.registered === true
  const wide = widened && id !== 'unconditional'
  const shape =
    id === 'combined'
      ? '登録済みのスクリプトに、この引数の分を書き足しています。'
      : id === 'conditional'
        ? wide
          ? ''
          : '記録と同じ引数のときだけこの結果を返し、ほかの引数では元の処理を行います。'
        : always
          ? '引数によらず、いつもこの結果を返すので、ほかの処理でも、元の処理を行わなくなります。'
          : ''
  const text =
    shape +
    (wide ? '引数の違うリクエストと比べたので、値の違う引数を条件から外しています。残りの引数が同じなら、ほかの処理にもこの結果を返します。' : '') +
    (replaces ? '登録すると、いまのスタブと置き換わります。' : '')
  return notes.length === 0
    ? { kind: always || wide || replaces ? 'warn' : 'ok', text: `記録と同じ結果になることを確かめたスクリプトを入れました。${text}「登録」を押すと効きます。` }
    : { kind: 'warn', text: `作ったスクリプトには注意があります。${text}先頭のコメントを確かめ、必要なら直してから登録してください。` }
}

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

/** 作ったスクリプトを入れる。選べる形が複数あれば、書き足した形、条件つき、いつも返す形の順に並べて、先頭を入れる。 */
function applyScript(s: RecordScript, widened: boolean, prepare: Props['onPrepareStub']) {
  const shapes: ScriptShape[] = []
  const add = (id: ScriptShapeId, f: { script: string; notes: string[] }) =>
    shapes.push({ id, script: f.script, message: scriptMessage(s, id, f.notes, widened) })
  if (s.combined) add('combined', s.combined)
  // 条件のない形(古い応答を含む)は、いつも返す形として扱う。
  add(s.conditional === true ? 'conditional' : 'unconditional', s)
  if (s.unconditional) add('unconditional', s.unconditional)
  prepare(s.className, s.method, shapes[0]!.script, shapes[0]!.message, shapes)
}

function RecordItem({
  r,
  rec,
}: {
  r: RecordSummary
  rec: ReturnType<typeof useRecording>
}) {
  const label = `#${r.id} ${r.request}`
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
          <span className="muted mono">#{r.id}</span>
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

export function RecordingPanel({ active, onPrepareStub }: Props) {
  const rec = useRecording(active)
  const [confirming, setConfirming] = useState(false)
  const { status, records } = rec
  const pairBase = records?.find((r) => r.id === rec.baseId)
  const pairTarget = records?.find((r) => r.id === rec.targetId)
  const warnings = pairBase && pairTarget ? pairWarnings(pairBase, pairTarget) : null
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
      // 待つ間に一覧が替わっても、押したときの組で決める。
      const widened =
        target !== undefined &&
        rec.comparison.kind === 'done' &&
        losesIdentifyingArguments(rec.comparison.comparison, records ?? [], call, target.call)
      void rec.makeScript(key, id, call, target, (s) => applyScript(s, widened, onPrepareStub))
    },
  }

  let body
  if (status.kind === 'idle' || status.kind === 'loading') {
    body = <p className="muted">読込み中…</p>
  } else if (status.kind === 'unsupported') {
    body = (
      <div className="notice warn">
        <strong>この対象アプリは呼出しの記録に対応していません</strong>
        <p>
          対象アプリの core を新しくする必要があります。「呼出し」と「スタブ」はそのまま使えます。
        </p>
      </div>
    )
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
        {status.masked && (
          <p className="hint">
            {status.masked.length > 0 ? (
              <>
                パスワードなどの値(名前に {status.masked.join('、')} を含むもの)は隠して、<span className="mono">***(a1b2c3)</span> のように示します。かっこの中が同じなら、同じ値です。
              </>
            ) : (
              'パスワードなどの値も、隠さずに残します(対象アプリの sidedoor.recording.mask が空です)。'
            )}
          </p>
        )}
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
                基準 #{rec.baseId} と比較先 #{rec.targetId} を比べます。
                {warnings?.argumentsDiffer && '引数の値が違います。'}
                {warnings?.baseReplaced && '基準に、スタブで差し替えた結果があります。'}
              </span>
            )}
            {!rec.canCompare && <span className="muted">基準と比較先に、違う記録を1件ずつ選ぶと比べられます。</span>}
            {rec.comparison.kind === 'running' && <span className="muted">比べています…</span>}
          </div>
        </section>

        <div ref={comparisonEl}>
          <div role="status" aria-live="polite">
            {rec.comparison.kind === 'failed' && <FailureView failure={rec.comparison.failure} />}
          </div>
          {rec.comparison.kind === 'done' && (
            <ComparisonView
              comparison={rec.comparison.comparison}
              script={script}
              onPrepare={(c, m) => onPrepareStub(c, m)}
              onPrepareRollback={(p) =>
                p.transactionInside
                  ? onPrepareStub(p.className, p.method, ROLLBACK_INSIDE_SCRIPT, ROLLBACK_INSIDE_MESSAGE)
                  : onPrepareStub(p.className, p.method, ROLLBACK_SCRIPT, ROLLBACK_MESSAGE)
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
