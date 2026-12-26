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

import type { DifferenceKind, ListedRecord, RecordCall, RecordFirstCall, RecordSummary, SuggestedPair } from './types'

/** 記録中に、一覧と状態を自動で取り直す間隔(ミリ秒)。前の応答が終わってから数える。 */
export const AUTO_REFRESH_MS = 2000

/** 失敗した記録か(一覧の赤いバッジと同じ基準)。 */
export const isFailedStatus = (status: number): boolean => status >= 400

/** 比べる2件の id。選んでいないほうは null。 */
export interface PairIds {
  baseId: number | null
  targetId: number | null
}

/** 画面に出す記録の番号。id の下5桁(176675234500012 なら #12)で、サーバが作る文言やスクリプトのコメントの番号と同じ。 */
export const recordNo = (id: number): string => `#${id % 100000}`

/**
 * 前の一覧の記録が、消されたか、別の記録に入れ替わったか。
 *
 * 記録の id は起動し直しても戻らず、後の記録ほど大きい。前の一覧の最も新しい記録以前のものが、次の一覧に1件もなければ、入れ替わっている。
 * 古い記録が上限で押し出されただけなら、新しい記録は残るので false。
 */
export function recordsReset(prev: RecordSummary[], next: RecordSummary[]): boolean {
  if (prev.length === 0) return false
  const newest = Math.max(...prev.map((r) => r.id))
  return !next.some((r) => r.id <= newest)
}

/** スタブが結果を差し替えたか。 */
export const isReplaced = (x: { replaced?: boolean }): boolean => !!x.replaced

/**
 * 比べる組。手で選んだ記録(picked)は動かさず、選んでいないほうは、その記録についてサーバが勧めるものにする。
 * どちらも選んでいなければ、サーバが勧める組(suggested)。求められないほうは null。
 */
export function selectPair(records: ListedRecord[], picked: PairIds, suggested?: SuggestedPair): PairIds {
  const { baseId, targetId } = picked
  if (baseId !== null && targetId !== null) return picked
  if (targetId !== null) return { baseId: records.find((r) => r.id === targetId)?.suggestedBase ?? null, targetId }
  if (baseId !== null) return { baseId, targetId: records.find((r) => r.id === baseId)?.suggestedTarget ?? null }
  return suggested ? { baseId: suggested.base, targetId: suggested.target } : picked
}

/** 一覧に添えるときの、引数1つの長さの上限。後ろの引数も見えるようにする。 */
const MAX_ARGUMENT_LABEL = 40

/**
 * リクエストを代表する呼出し。例: OrderService#place("A-001", 1)。メソッドは引数の型を除く。
 * short なら、長い引数を途中で切る。
 */
export function firstCallLabel(c: RecordFirstCall, short = false): string {
  const name = c.method.slice(0, c.method.indexOf('('))
  const args = c.arguments.map((a) => {
    const chars = Array.from(a)
    return short && chars.length > MAX_ARGUMENT_LABEL ? `${chars.slice(0, MAX_ARGUMENT_LABEL - 1).join('')}…` : a
  })
  return `${c.className.slice(c.className.lastIndexOf('.') + 1)}#${name}(${args.join(', ')})`
}

const KIND_LABELS: Record<DifferenceKind, string> = {
  EXCEPTION: '例外が違う',
  PRESENCE: '戻り値が null・空・0・false かどうかが違う',
  TYPE: '戻り値の型が違う',
  VALUE: '戻り値の値が違う',
  CALL: '呼び出したメソッドが違う',
}

/** 違いの種類(kind)の日本語。 */
export function kindLabel(kind: DifferenceKind): string {
  return KIND_LABELS[kind]
}

/** 開始時刻。読めなければそのまま返す。 */
export function formatStarted(iso: string): string {
  const d = new Date(iso)
  if (Number.isNaN(d.getTime())) return iso
  const p = (n: number, w = 2) => String(n).padStart(w, '0')
  return `${p(d.getMonth() + 1)}/${p(d.getDate())} ${p(d.getHours())}:${p(d.getMinutes())}:${p(d.getSeconds())}.${p(d.getMilliseconds(), 3)}`
}

/** この呼出しがトランザクションを始めたか。transaction は、始めたメソッドの <クラス名>.<メソッド名>。 */
export function startedTransaction(call: Pick<RecordCall, 'className' | 'method' | 'transaction'>): boolean {
  if (!call.transaction) return false
  const name = call.method.slice(0, call.method.indexOf('('))
  return call.transaction === `${call.className}.${name}`
}

/** スタブの対象にする呼出し。両側があれば比較先、なければ基準。 */
export function stubTarget(
  base: RecordCall | undefined,
  target: RecordCall | undefined,
): { className: string; method: string } | null {
  const side = target ?? base
  return side ? { className: side.className, method: side.method } : null
}

/** 更新だけを取り消すスタブの戻り値のスクリプト(docs/architecture.md §3.7 の最初の書き方)。 */
export const ROLLBACK_SCRIPT = [
  "const tx = Java.type('org.springframework.transaction.interceptor.TransactionAspectSupport').currentTransactionStatus()",
  'const result = proceed()',
  'tx.flush()            // JPA で、まだ送っていない SQL を送る',
  'tx.setRollbackOnly()  // 更新だけを取り消す',
  'result',
].join('\n')

/** 同じく、トランザクションがメソッドの中で始まるときのもの(同 §3.7 の2つ目の書き方)。外側に作って、中のものをまとめる。 */
export const ROLLBACK_INSIDE_SCRIPT = [
  "const manager = appctx.getBean(Java.type('org.springframework.transaction.PlatformTransactionManager').class)",
  "const Template = Java.type('org.springframework.transaction.support.TransactionTemplate')",
  'new Template(manager).execute(tx => {',
  '    const result = proceed()',
  '    tx.flush()            // JPA で、まだ送っていない SQL を送る',
  '    tx.setRollbackOnly()  // 更新だけを取り消す',
  '    return result',
  '})',
].join('\n')

/** 例外のメッセージを畳む閾値。文字数(コードポイント)か行数のどちらかを超えたら畳む。 */
export const MESSAGE_MAX_CHARS = 200
export const MESSAGE_MAX_LINES = 4
/** 畳んだときに残す、先頭の行数と文字数。 */
export const MESSAGE_HEAD_LINES = 3
export const MESSAGE_HEAD_CHARS = 160

/**
 * 長い例外のメッセージの、畳んだときの表示。短ければ null(畳まない)。
 * 文字数はコードポイントで数え、サロゲートペアの途中では切らない。画面での高さは測らない。
 */
export function foldMessage(message: string): string | null {
  const chars = Array.from(message)
  const lines = message.split(/\r\n|\r|\n/)
  if (chars.length <= MESSAGE_MAX_CHARS && lines.length <= MESSAGE_MAX_LINES) return null
  const head = lines.slice(0, MESSAGE_HEAD_LINES).join('\n')
  return `${Array.from(head).slice(0, MESSAGE_HEAD_CHARS).join('')}…`
}
