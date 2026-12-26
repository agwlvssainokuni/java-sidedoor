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

import type { Target } from './types'

/** 失敗の種類。結果の欄と同じく、メソッドが投げた例外と、呼び出せなかったエラーを分ける。 */
export type HistoryFailure = 'THREW' | 'ERROR'

export interface HistoryEntry extends Target {
  script: string
  at: number
  /** 失敗したときだけ付く。成功したとき、結果を待っている間、この項目がなかった頃の履歴では付かない。 */
  failure?: HistoryFailure
}

export const HISTORY_KEY = 'sidedoor.history'
const KEY = HISTORY_KEY
export const HISTORY_LIMIT = 20

const PREVIEW_MAX = 120

/**
 * 一覧の行に添える、引数のスクリプトの1行表示。コメントだけの行は除き、空白と改行は1つの空白にまとめる。
 * 残りの幅での省略は CSS に任せ、ここでは読み上げが長くなりすぎないところで切る。
 */
export function scriptPreview(script: string): string {
  const code = script
    .split(/\r\n|\r|\n/)
    .filter((line) => !line.trimStart().startsWith('//'))
    .join(' ')
    .replace(/\s+/g, ' ')
    .trim()
  if (code === '') return '(引数なし)'
  const chars = Array.from(code)
  return chars.length <= PREVIEW_MAX ? code : `${chars.slice(0, PREVIEW_MAX).join('')}…`
}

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

/** 読めなければ null(使えない・壊れている)。保存がなければ空の履歴。 */
function readStored(): HistoryEntry[] | null {
  try {
    const raw = localStorage.getItem(KEY)
    if (!raw) return []
    const v: unknown = JSON.parse(raw)
    return Array.isArray(v) ? v.filter(isEntry).slice(0, HISTORY_LIMIT) : null
  } catch {
    return null
  }
}

/** 壊れたデータや localStorage が使えない環境でも空の履歴として動く。 */
export function loadHistory(): HistoryEntry[] {
  return readStored() ?? []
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

/**
 * 新しい順。直前と同じ内容は重複させない(時刻だけ更新する)。
 * 別のタブで追加・消去された内容を失わないよう、保存の直前に読み直した内容へ足す。
 * 読めないときだけ、手元の履歴を土台にする。
 */
export function addHistory(list: HistoryEntry[], entry: HistoryEntry): HistoryEntry[] {
  const base = readStored() ?? list
  const rest = base[0] && same(base[0], entry) ? base.slice(1) : base
  const next = [entry, ...rest].slice(0, HISTORY_LIMIT)
  save(next)
  return next
}

/**
 * 結果が出た呼出しに、失敗の印を付ける。待っている間に消去されていれば、何もしない。
 * addHistory と同じく、別のタブでの変更を失わないよう、保存の直前に読み直した内容を直す。
 */
export function markFailure(list: HistoryEntry[], entry: HistoryEntry, failure: HistoryFailure): HistoryEntry[] {
  const mark = (l: HistoryEntry[]) => l.map((x) => (x.at === entry.at && same(x, entry) ? { ...x, failure } : x))
  const stored = readStored()
  // 保存できない環境では、手元の履歴だけを直す。
  if (!stored?.some((x) => x.at === entry.at && same(x, entry))) return mark(list)
  const next = mark(stored)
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
