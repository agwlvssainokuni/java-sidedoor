import type { HistoryEntry } from '../history'
import { Button } from './Button'
import { toShortMethod } from '../targets'

interface Props {
  entries: HistoryEntry[]
  onSelect: (entry: HistoryEntry) => void
  onClear: () => void
}

export function HistoryList({ entries, onSelect, onClear }: Props) {
  return (
    <section className="card" aria-label="履歴">
      <div className="card-head">
        <h2>履歴</h2>
        <div className="actions">
          <Button onClick={onClear} disabled={entries.length === 0}>
            履歴を消去
          </Button>
        </div>
      </div>
      {entries.length === 0 && <p className="muted">呼出しの履歴はありません。</p>}
      <ul className="list">
        {entries.map((e, i) => (
          <li key={`${e.at}-${i}`}>
            <button type="button" className="item" onClick={() => onSelect(e)} title={e.script || '(引数なし)'}>
              <span className="mono item-main">{toShortMethod(e.method)}</span>
              <span className="mono item-sub">
                {e.className}
                {e.beanName && ` @${e.beanName}`}
              </span>
              <span className="item-sub">{new Date(e.at).toLocaleString('ja-JP')}</span>
            </button>
          </li>
        ))}
      </ul>
    </section>
  )
}
