import type { Target } from './types'

export interface HistoryEntry extends Target {
  script: string
  at: number
}

const KEY = 'sidedoor.history'
export const HISTORY_LIMIT = 20

function isEntry(v: unknown): v is HistoryEntry {
  if (typeof v !== 'object' || v === null) return false
  const e = v as Record<string, unknown>
  return (
    typeof e.className === 'string' &&
    typeof e.method === 'string' &&
    typeof e.beanName === 'string' &&
    typeof e.script === 'string' &&
    typeof e.at === 'number'
  )
}

/** 壊れたデータや localStorage が使えない環境でも空の履歴として動く。 */
export function loadHistory(): HistoryEntry[] {
  try {
    const raw = localStorage.getItem(KEY)
    if (!raw) return []
    const v: unknown = JSON.parse(raw)
    return Array.isArray(v) ? v.filter(isEntry).slice(0, HISTORY_LIMIT) : []
  } catch {
    return []
  }
}

function save(list: HistoryEntry[]) {
  try {
    localStorage.setItem(KEY, JSON.stringify(list))
  } catch {
    // 保存できなくても画面の動作には影響させない。
  }
}

function same(a: HistoryEntry, b: HistoryEntry) {
  return (
    a.className === b.className &&
    a.method === b.method &&
    a.beanName === b.beanName &&
    a.script === b.script
  )
}

/** 新しい順。直前と同じ内容は重複させない(時刻だけ更新する)。 */
export function addHistory(list: HistoryEntry[], entry: HistoryEntry): HistoryEntry[] {
  const rest = list[0] && same(list[0], entry) ? list.slice(1) : list
  const next = [entry, ...rest].slice(0, HISTORY_LIMIT)
  save(next)
  return next
}

export function clearHistory(): HistoryEntry[] {
  try {
    localStorage.removeItem(KEY)
  } catch {
    // 同上。
  }
  return []
}
