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

import { useState } from 'react'
import type { Failure, StubInfo } from '../types'
import { simpleClassName, toShortMethod } from '../targets'
import { Button } from './Button'
import { ClassName } from './ClassName'
import { FailureView } from './FailureView'

interface Props {
  stubs: StubInfo[]
  loaded: boolean
  failure: Failure | null
  busy: boolean
  selected?: { className: string; method: string }
  onSelect: (stub: StubInfo) => void
  onRemove: (stub: StubInfo) => void
  onClear: () => void
  onReload: () => void
}

/** 動いた回数と、そのうち結果を差し替えた回数の説明。差し替えた回数は、古い対象アプリでは分からない。 */
export function runsText(runs: number, replaced: number | undefined): string {
  if (runs === 0) return 'まだ動いていません'
  if (replaced === undefined) return `${runs}回動きました`
  if (replaced === runs) return `${runs}回動き、結果を差し替えました`
  if (replaced === 0) return `${runs}回動きましたが、結果は差し替えていません`
  return `${runs}回動き、うち${replaced}回は結果を差し替えました`
}

export function StubList({ stubs, loaded, failure, busy, selected, onSelect, onRemove, onClear, onReload }: Props) {
  const [confirming, setConfirming] = useState(false)

  return (
    <section className="card" aria-label="スタブ一覧">
      <div className="card-head">
        <h2>スタブ一覧</h2>
        <div className="actions">
          <Button onClick={onReload} disabled={busy}>
            再読込み
          </Button>
          <Button className="danger" onClick={() => setConfirming(true)} disabled={busy || stubs.length === 0}>
            全解除
          </Button>
        </div>
      </div>

      {confirming && (
        <div className="confirm" role="group" aria-label="全解除の確認">
          <p>登録済みの {stubs.length} 件をすべて解除します。よろしいですか。</p>
          <div className="actions">
            <Button
              className="danger solid"
              disabled={busy}
              onClick={() => {
                setConfirming(false)
                onClear()
              }}
            >
              すべて解除する
            </Button>
            <Button onClick={() => setConfirming(false)}>やめる</Button>
          </div>
        </div>
      )}

      {failure && <FailureView failure={failure} />}
      {!failure && loaded && stubs.length === 0 && <p className="muted">登録済みのスタブはありません。</p>}
      {!failure && !loaded && <p className="muted">読込み中…</p>}

      <ul className="list">
        {stubs.map((s) => {
          const isSel = selected?.className === s.className && selected.method === s.method
          return (
            <li key={`${s.className}#${s.method}`} className={isSel ? 'selected' : undefined}>
              <button type="button" className="item" onClick={() => onSelect(s)} aria-current={isSel ? 'true' : undefined} title={`${s.className}#${s.method}`}>
                <span className="mono item-main">{toShortMethod(s.method)}</span>
                <span className="mono item-sub"><ClassName name={s.className} /></span>
                {s.runs !== undefined && <span className="item-sub">{runsText(s.runs, s.replaced)}</span>}
              </button>
              <Button
                className="small"
                onClick={() => onRemove(s)}
                disabled={busy}
                aria-label={`解除: ${simpleClassName(s.className)}#${toShortMethod(s.method)}`}
              >
                解除
              </Button>
            </li>
          )
        })}
      </ul>
    </section>
  )
}
