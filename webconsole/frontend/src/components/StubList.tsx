import { useState } from 'react'
import type { Failure, StubInfo } from '../types'
import { simpleClassName, toShortMethod } from '../targets'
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

export function StubList({ stubs, loaded, failure, busy, selected, onSelect, onRemove, onClear, onReload }: Props) {
  const [confirming, setConfirming] = useState(false)

  return (
    <section className="card" aria-label="スタブ一覧">
      <div className="card-head">
        <h2>スタブ一覧</h2>
        <div className="actions">
          <button type="button" onClick={onReload} disabled={busy}>
            再読込み
          </button>
          <button type="button" className="danger" onClick={() => setConfirming(true)} disabled={busy || stubs.length === 0}>
            全解除
          </button>
        </div>
      </div>

      {confirming && (
        <div className="confirm" role="group" aria-label="全解除の確認">
          <p>登録済みの {stubs.length} 件をすべて解除します。よろしいですか。</p>
          <div className="actions">
            <button
              type="button"
              className="danger solid"
              onClick={() => {
                setConfirming(false)
                onClear()
              }}
            >
              すべて解除する
            </button>
            <button type="button" onClick={() => setConfirming(false)}>
              やめる
            </button>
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
                <span className="mono item-sub">{s.className}</span>
              </button>
              <button
                type="button"
                className="small"
                onClick={() => onRemove(s)}
                disabled={busy}
                aria-label={`解除: ${simpleClassName(s.className)}#${toShortMethod(s.method)}`}
              >
                解除
              </button>
            </li>
          )
        })}
      </ul>
    </section>
  )
}
