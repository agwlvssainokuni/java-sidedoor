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

import { toShortMethod } from './targets'
import type { Comparison, DifferenceSide, Failure, RecordCall, RecordFirstCall, RecordSummary } from './types'

/** 記録中に、一覧と状態を自動で取り直す間隔(ミリ秒)。前の応答が終わってから数える。 */
export const AUTO_REFRESH_MS = 2000

/** 失敗した記録か(一覧の赤いバッジと同じ基準)。 */
export const isFailedStatus = (status: number): boolean => status >= 400

/** 比べる2件の id。選んでいないほうは null。 */
export interface PairIds {
  baseId: number | null
  targetId: number | null
}

/**
 * 前の一覧の記録が、消されたか、別の記録に入れ替わったか。
 *
 * 記録の id は、対象アプリが動いている間は増えるだけで、起動し直すと1から振り直される。古い記録が上限で押し出されただけなら false。
 */
export function recordsReset(prev: RecordSummary[], next: RecordSummary[]): boolean {
  if (prev.length === 0) return false
  const newest = (list: RecordSummary[]) => Math.max(0, ...list.map((r) => r.id))
  const startedAt = new Map(prev.map((r) => [r.id, r.startedAt]))
  return newest(next) < newest(prev) || next.some((r) => startedAt.has(r.id) && startedAt.get(r.id) !== r.startedAt)
}

/**
 * 目印(場所:値)のうち、値の違うものの数。
 *
 * どちらかにしかない場所は数えない。失敗したリクエストは途中で終わり、エラー応答の処理のように、失敗したときだけ動くものもある。
 * 同じ場所が1つもなければ、別の処理なので、すべて違うとする。
 */
const differing = (target: string[], base: string[]): number => {
  const place = (mark: string) => mark.slice(0, mark.indexOf(':'))
  const values = new Set(base)
  const places = new Set(base.map(place))
  const common = target.filter((m) => places.has(place(m)))
  return common.length === 0 ? target.length : common.filter((m) => !values.has(m)).length
}

/**
 * 比較先から見た、基準との引数の値の違い。[値の違い, 毎回変わりそうな値の違い] の数で、どちらも小さいほど近い。
 *
 * 古い対象アプリでは目印がないので、最初の呼出しが同じかを見る。
 * それもどちらにもなければ同じとみなし、片方だけにあれば違うとする。
 */
export function inputDistance(target: RecordSummary, base: RecordSummary): [number, number] {
  if (target.inputs && base.inputs) {
    return [differing(target.inputs.values, base.inputs.values), differing(target.inputs.changing, base.inputs.changing)]
  }
  return [JSON.stringify(target.firstCall) === JSON.stringify(base.firstCall) ? 0 : 1, 0]
}

/** 数の並びの大小。先のものほど優先する。 */
const compareRanks = (a: number[], b: number[]): number => a.map((n, i) => n - b[i]!).find((d) => d !== 0) ?? 0

/** スタブが結果を差し替えたか。古い対象アプリには replaced がないので、stubbed で代える。 */
export const isReplaced = (x: { stubbed?: boolean; replaced?: boolean }): boolean => x.replaced ?? !!x.stubbed

/** 基準にする成功の優先順。小さいほど優先: 引数の値が近い、スタブで差し替えていない。 */
const baseRank = (target: RecordSummary, r: RecordSummary): number[] => [...inputDistance(target, r), isReplaced(r) ? 1 : 0]

/** records[i] より古い、同じリクエストの成功のうち、基準にふさわしいもの。同順位なら新しいもの。records は新しい順。 */
const previousSuccess = (records: RecordSummary[], i: number): RecordSummary | undefined => {
  const target = records[i]!
  let best: RecordSummary | undefined
  for (const r of records.slice(i + 1)) {
    if (r.request !== target.request || isFailedStatus(r.status)) continue
    if (!best || compareRanks(baseRank(target, r), baseRank(target, best)) < 0) best = r
  }
  return best
}

/**
 * 比べる記録の提案。records は新しい順。
 * 「それより古い、同じリクエストの成功がある失敗」のうち最も新しいものを比較先にし、基準は previousSuccess で選ぶ。
 */
export function suggestPair(records: RecordSummary[]): { baseId: number; targetId: number } | null {
  for (let i = 0; i < records.length; i++) {
    if (!isFailedStatus(records[i]!.status)) continue
    const base = previousSuccess(records, i)
    if (base) return { baseId: base.id, targetId: records[i]!.id }
  }
  return null
}

/**
 * 比べる組。手で選んだ記録(picked)は動かさず、選んでいないほうを一覧から求める。
 * 比較先だけなら、基準は previousSuccess で。基準だけなら、同じリクエストの失敗のうち、引数の値が近いもの、新しいものの順に比較先にする
 * (基準より古くてもよい)。どちらも手で選んでいなければ、suggestPair。求められないほうは null。
 */
export function selectPair(records: RecordSummary[], picked: PairIds): PairIds {
  const { baseId, targetId } = picked
  if (baseId !== null && targetId !== null) return picked
  if (targetId !== null) {
    const i = records.findIndex((r) => r.id === targetId)
    return { baseId: i < 0 ? null : (previousSuccess(records, i)?.id ?? null), targetId }
  }
  if (baseId !== null) {
    const base = records.find((r) => r.id === baseId)
    const failures = records.filter((r) => r.id !== baseId && r.request === base?.request && isFailedStatus(r.status))
    // sort は、同順位のものの順(新しい順)を保つ。
    const [failed] = [...failures].sort((a, b) => compareRanks(inputDistance(a, base!), inputDistance(b, base!)))
    return { baseId, targetId: failed?.id ?? null }
  }
  return suggestPair(records) ?? picked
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

/** 選んだ組についての注意。基準と比較先の、片方でも手がかりがなければ引数は見ない。毎回変わりそうな値の違いは知らせない。 */
export function pairWarnings(base: RecordSummary, target: RecordSummary): { argumentsDiffer: boolean; baseReplaced: boolean } {
  return {
    argumentsDiffer: !!base.firstCall && !!target.firstCall && inputDistance(target, base)[0] > 0,
    baseReplaced: isReplaced(base),
  }
}

/**
 * 比べた結果から作るスクリプトの条件から、別の処理と見分けるための引数が外れるか。
 *
 * サーバは、比べた相手と値の違う引数を条件に含めない。日時のように毎回変わる引数なら、それでよい。
 * 内容の違うリクエストの組(別の注文など)では、外れるのは見分けに要る引数なので、ほかの処理にも効いてしまう。
 */
export function losesIdentifyingArguments(comparison: Comparison, records: RecordSummary[], call: number, targetCall: number): boolean {
  const base = records.find((r) => r.id === comparison.base)
  const target = records.find((r) => r.id === comparison.target)
  if (!base || !target || !pairWarnings(base, target).argumentsDiffer) return false
  const diff = comparison.differences.find((d) => d.base?.index === call && d.target?.index === targetCall)
  return !!diff && JSON.stringify(diff.base?.arguments) !== JSON.stringify(diff.target?.arguments)
}

const KIND_LABELS: Record<string, string> = {
  EXCEPTION: '例外が違う',
  PRESENCE: '戻り値が null・空・0・false かどうかが違う',
  TYPE: '戻り値の型が違う',
  VALUE: '戻り値の値が違う',
  CALL: '呼び出したメソッドが違う',
}

/** 違いの種類(kind)の日本語。知らない種類はそのまま示す。 */
export function kindLabel(kind: string): string {
  return KIND_LABELS[kind] ?? kind
}

/**
 * 記録に対応していない古い対象アプリの応答か。
 * 経路がない 404(PATH_NOT_FOUND、code のない JSON、JSON でない応答)がそれにあたる。
 * RECORD_NOT_FOUND など、code のある 404 は対象アプリが理解している応答なので含めない。
 */
export function isUnsupported(failure: Failure): boolean {
  if (failure.type === 'not-json') return failure.status === 404
  if (failure.type !== 'http' || failure.status !== 404) return false
  return failure.error.code === 'PATH_NOT_FOUND' || failure.error.code === 'UNKNOWN'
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

/** スタブの対象にする呼出し。両側があれば比較先、なければ基準。method が略されていれば null。 */
export function stubTarget(
  base: DifferenceSide | undefined,
  target: DifferenceSide | undefined,
): { className: string; method: string } | null {
  const side = target ?? base
  return side?.method ? { className: side.className, method: side.method } : null
}

export function shortName(className: string, method: string): string {
  return `${className.slice(className.lastIndexOf('.') + 1)}#${toShortMethod(method)}`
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
