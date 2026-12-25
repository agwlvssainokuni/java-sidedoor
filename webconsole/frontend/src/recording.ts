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
import type { DifferenceSide, Failure, RecordCall } from './types'

/** 記録中に、一覧と状態を自動で取り直す間隔(ミリ秒)。前の応答が終わってから数える。 */
export const AUTO_REFRESH_MS = 2000

const KIND_LABELS: Record<string, string> = {
  EXCEPTION: '例外が違う',
  PRESENCE: '戻り値が null・空・0・false かどうかが違う',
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
