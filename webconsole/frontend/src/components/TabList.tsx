import type { KeyboardEvent } from 'react'

export interface TabDef<K extends string> {
  key: K
  label: string
}

/** WAI-ARIA のタブパターン(矢印キー、Home、End。選択と同時に切り替える)。 */
export function TabList<K extends string>({
  tabs,
  selected,
  onSelect,
  idPrefix,
}: {
  tabs: TabDef<K>[]
  selected: K
  onSelect: (key: K) => void
  idPrefix: string
}) {
  function onKeyDown(e: KeyboardEvent<HTMLDivElement>) {
    const i = tabs.findIndex((t) => t.key === selected)
    let next = -1
    if (e.key === 'ArrowRight') next = (i + 1) % tabs.length
    else if (e.key === 'ArrowLeft') next = (i - 1 + tabs.length) % tabs.length
    else if (e.key === 'Home') next = 0
    else if (e.key === 'End') next = tabs.length - 1
    if (next < 0) return
    e.preventDefault()
    const key = tabs[next]!.key
    onSelect(key)
    document.getElementById(`${idPrefix}-tab-${key}`)?.focus()
  }
  return (
    <div role="tablist" aria-label="操作" className="tablist" onKeyDown={onKeyDown}>
      {tabs.map((t) => (
        <button
          key={t.key}
          type="button"
          role="tab"
          id={`${idPrefix}-tab-${t.key}`}
          aria-selected={t.key === selected}
          aria-controls={`${idPrefix}-panel-${t.key}`}
          tabIndex={t.key === selected ? 0 : -1}
          onClick={() => onSelect(t.key)}
        >
          {t.label}
        </button>
      ))}
    </div>
  )
}
