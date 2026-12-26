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

import { useEffect, useId, useRef, useState } from 'react'
import { kindLabel } from '../recording'
import { reveal } from '../reveal'
import { shortName, withStubName } from '../targets'
import type { DifferenceKind, NewStub, ReplayPlan, ReplayStub } from '../types'
import { Button } from './Button'
import { OpStatus } from './OpStatus'
import type { OpMessage } from './OpStatus'

interface Props {
  plan: ReplayPlan
  /** 失敗した記録と比べて作ったか。違うなら、成功した記録だけから作っている。 */
  compared: boolean
  /** いま選んでいる組のものではない。続けて登録しないよう、ボタンを目立たせない。 */
  stale: boolean
  /** スタブの登録や解除の最中か。 */
  busy: boolean
  onRegister: (stubs: NewStub[], setMessage: (m: OpMessage) => void) => void
  /** 1つだけを、スタブのタブで開く。 */
  onEdit: (stub: ReplayStub) => void
}

const differenceLabel = (d: DifferenceKind | undefined) =>
  d === undefined ? '結果は同じ' : d === 'CALL' ? '失敗したときは行われなかった' : kindLabel(d)

function Item({
  stub,
  compared,
  checked,
  onCheck,
  onEdit,
}: {
  stub: ReplayStub
  compared: boolean
  checked: boolean
  onCheck: (on: boolean) => void
  onEdit: () => void
}) {
  const id = useId()
  const target = shortName(stub.className, stub.method)
  return (
    <li>
      <label className="pick">
        <input type="checkbox" checked={checked} onChange={(e) => onCheck(e.target.checked)} aria-describedby={id} />
        <span className="mono wrap" title={`${stub.className}#${stub.method}`}>
          {target}
          {stub.name && <> <span className="muted">@{stub.name}</span></>}
        </span>
      </label>
      <div className="replay-more">
        <span id={id}>
          {compared && (
            <span className={`badge ${stub.difference === undefined || stub.difference === 'CALL' ? 'off' : 'ng'}`}>
              {differenceLabel(stub.difference)}
            </span>
          )}{' '}
          {stub.form === 'UNCONDITIONAL' && <span className="badge warn">いつも返す</span>}
        </span>
        <details>
          <summary>
            スクリプトを見る<span className="sr-only">: {target}</span>
          </summary>
          <pre className="mono value">{stub.script}</pre>
        </details>
        <Button className="small" onClick={onEdit} aria-label={`スタブのタブで直す: ${withStubName(target, stub.name)}`}>
          スタブのタブで直す
        </Button>
      </div>
      {[...stub.notes, ...stub.warnings].map((c, i) => (
        <p key={i} className="notice warn">注意: {c}</p>
      ))}
    </li>
  )
}

/**
 * 成功した記録と同じ結果にするスタブを、まとめて選び、登録する。
 * 組を取り直す間は、呼ぶ側が出さないので、前の組で選んだものと文言は残らない。
 */
export function ReplayStubs({ plan, compared, stale, busy, onRegister, onEdit }: Props) {
  const [chosen, setChosen] = useState(() => new Set(plan.stubs.filter((s) => s.recommended)))
  const [message, setMessage] = useState<OpMessage>({ kind: 'none' })
  const messageEl = useRef<HTMLDivElement>(null)
  useEffect(() => {
    if (message.kind === 'ok' || message.kind === 'failed') reveal(messageEl.current)
  }, [message])

  const choose = (s: ReplayStub, on: boolean) => {
    const next = new Set(chosen)
    if (on) next.add(s)
    else next.delete(s)
    setChosen(next)
  }
  // 直して登録したものを、あとでまとめて登録したときに上書きしないよう、選択から外す。
  const edit = (s: ReplayStub) => {
    choose(s, false)
    onEdit(s)
  }
  const items = (stubs: ReplayStub[], label: string) => (
    <ul className="plain replay" aria-label={label}>
      {stubs.map((s) => (
        <Item key={s.call} stub={s} compared={compared} checked={chosen.has(s)} onCheck={(on) => choose(s, on)} onEdit={() => edit(s)} />
      ))}
    </ul>
  )

  const recommended = plan.stubs.filter((s) => s.recommended)
  const others = plan.stubs.filter((s) => !s.recommended)
  const othersLabel = compared
    ? `差し替えなくてよいと見込んだもの(${others.length}件)`
    : `ほかのリクエストにも同じ結果を返すので、選んでいないもの(${others.length}件)`
  // 比べたときは、結果の違うものだけが、失敗の原因になりうる。
  const unavailable = plan.unavailable.filter((u) => !compared || u.difference !== undefined)
  // 見えている順(勧めるもの、ほかのもの)に登録する。
  const targets = [...recommended, ...others].filter((s) => chosen.has(s))

  return (
    <section className="candidate" aria-label="まとめてスタブにする">
      <h3>まとめてスタブにする</h3>
      <p className="hint">
        {compared
          ? '失敗の原因と、その先の処理を、成功した記録と同じ結果にします。リポジトリや外部サービスのような末端だけを差し替え、それを使う処理は本来のコードが動きます。'
          : '同じリクエストをもう一度送っても、この記録と同じ結果にします。リポジトリや外部サービスのような末端だけを、読み込みも含めて、記録したときの結果に差し替えます。'}
      </p>
      {plan.stubs.length === 0 && <p>この記録から作れるスタブはありません。</p>}
      {recommended.length > 0 && items(recommended, '登録を勧めるスタブ')}
      {others.length > 0 && (
        <details>
          <summary>{othersLabel}</summary>
          {items(others, othersLabel)}
        </details>
      )}
      {unavailable.length > 0 && (
        <div className="notice warn">
          <strong>作れなかったもの</strong>
          <ul className="plain" aria-label="作れなかったもの">
            {unavailable.map((u) => (
              <li key={u.call}>
                <span className="mono wrap">{shortName(u.className, u.method)}</span> <span className="wrap">{u.reason}</span>
              </li>
            ))}
          </ul>
        </div>
      )}
      {plan.stubs.length > 0 && (
        <div className="actions bar">
          <Button
            className={stale ? undefined : 'primary'}
            onClick={() => onRegister(targets, setMessage)}
            disabled={busy || targets.length === 0}
          >
            {targets.length}件のスタブを登録
          </Button>
          {targets.length === 0 && <span className="muted">登録するスタブを選んでください。</span>}
          {/* 結果の先頭の知らせは、ここを見ているときには、画面の外にある。 */}
          {stale && <span className="muted">前に比べた組のものです。「比べる」を押すと、いまの組のものに替わります。</span>}
        </div>
      )}
      <div ref={messageEl}>
        <OpStatus message={message} />
      </div>
    </section>
  )
}
