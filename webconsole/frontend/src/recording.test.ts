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

import { isUnsupported, kindLabel, ROLLBACK_SCRIPT, selectPair, startedTransaction, stubTarget, suggestPair } from './recording'

describe('recording', () => {
  it('経路がない 404 だけを、記録に対応していない応答とみなす', () => {
    const http = (status: number, code: string) => ({ type: 'http' as const, status, error: { code, message: 'm' } })
    expect(isUnsupported(http(404, 'PATH_NOT_FOUND'))).toBe(true)
    expect(isUnsupported(http(404, 'UNKNOWN'))).toBe(true)
    expect(isUnsupported({ type: 'not-json', status: 404, snippet: '' })).toBe(true)
    expect(isUnsupported(http(404, 'RECORD_NOT_FOUND'))).toBe(false)
    expect(isUnsupported(http(502, 'BACKEND_UNAVAILABLE'))).toBe(false)
    expect(isUnsupported({ type: 'network', message: 'x' })).toBe(false)
  })

  it('トランザクションを始めた呼出しは、transaction がクラス名.メソッド名と一致する', () => {
    const c = { className: 'a.B', method: 'save(java.lang.String)' }
    expect(startedTransaction({ ...c, transaction: 'a.B.save' })).toBe(true)
    expect(startedTransaction({ ...c, transaction: 'a.B.register' })).toBe(false)
    expect(startedTransaction(c)).toBe(false)
  })

  it('スタブの対象は、両側があれば比較先、なければ基準。method が略されていれば null', () => {
    const b = { index: 0, className: 'a.B', method: 'x()' }
    const t = { index: 0, className: 'a.C', method: 'y()' }
    expect(stubTarget(b, t)).toEqual({ className: 'a.C', method: 'y()' })
    expect(stubTarget(b, undefined)).toEqual({ className: 'a.B', method: 'x()' })
    expect(stubTarget({ index: 0, className: 'a.B' }, undefined)).toBeNull()
  })

  it('kind の日本語。知らない種類はそのまま', () => {
    expect(kindLabel('EXCEPTION')).toBe('例外が違う')
    expect(kindLabel('NEW')).toBe('NEW')
  })

  it('取消しのスクリプトは5行で、tx を元の処理より先に取る', () => {
    const lines = ROLLBACK_SCRIPT.split('\n')
    expect(lines).toHaveLength(5)
    expect(lines[0]).toMatch(/^const tx = /)
    expect(lines[1]).toBe('const result = proceed()')
  })
})

describe('suggestPair', () => {
  const rec = (id: number, request: string, status: number) => ({
    id, startedAt: '2026-12-24T10:00:00+09:00', request, status, callCount: 1,
  })
  const POST = 'POST /api/customers/bob'

  it('組がなければ null(空、失敗だけ、成功だけ)', () => {
    expect(suggestPair([])).toBeNull()
    expect(suggestPair([rec(2, POST, 500), rec(1, POST, 404)])).toBeNull()
    expect(suggestPair([rec(2, POST, 200), rec(1, POST, 201)])).toBeNull()
  })

  it('成功が失敗より新しいだけなら null。失敗より古い成功だけを基準にする', () => {
    expect(suggestPair([rec(2, POST, 201), rec(1, POST, 500)])).toBeNull()
    expect(suggestPair([rec(3, POST, 201), rec(2, POST, 500), rec(1, POST, 201)])).toEqual({ baseId: 1, targetId: 2 })
  })

  it('リクエスト(クエリを含む)が違えば組にしない', () => {
    expect(suggestPair([rec(2, 'GET /api/customers?name=bob', 500), rec(1, 'GET /api/customers?name=alice', 200)])).toBeNull()
    expect(suggestPair([rec(2, 'GET /a', 500), rec(1, 'GET /b', 200)])).toBeNull()
  })

  it('複数の組があれば、最も新しい失敗を比較先にする', () => {
    const list = [rec(6, 'GET /a', 200), rec(5, POST, 500), rec(4, 'GET /a', 500), rec(3, POST, 201), rec(2, 'GET /a', 200), rec(1, POST, 201)]
    expect(suggestPair(list)).toEqual({ baseId: 3, targetId: 5 })
  })

  it('基準は、その失敗より古い同じリクエストの成功のうち最も新しいもの', () => {
    expect(suggestPair([rec(4, POST, 500), rec(3, POST, 201), rec(2, POST, 200), rec(1, POST, 201)])).toEqual({ baseId: 3, targetId: 4 })
    // 間の失敗は基準にしない
    expect(suggestPair([rec(3, POST, 500), rec(2, POST, 500), rec(1, POST, 201)])).toEqual({ baseId: 1, targetId: 3 })
  })

  it('3xx は成功、400 は失敗', () => {
    expect(suggestPair([rec(2, POST, 400), rec(1, POST, 302)])).toEqual({ baseId: 1, targetId: 2 })
    expect(suggestPair([rec(2, POST, 399), rec(1, POST, 200)])).toBeNull()
    expect(suggestPair([rec(2, POST, 500), rec(1, POST, 400)])).toBeNull()
  })
})

describe('selectPair', () => {
  const rec = (id: number, request: string, status: number) => ({
    id, startedAt: '2026-12-24T10:00:00+09:00', request, status, callCount: 1,
  })
  const NONE = { baseId: null, targetId: null }
  const A = 'POST /a'
  const B = 'GET /b'
  // 新しい順
  const list = [
    rec(8, B, 500), rec(7, A, 500), rec(6, A, 201), rec(5, B, 200), rec(4, A, 500), rec(3, A, 200), rec(2, B, 404), rec(1, A, 201),
  ]

  it('どちらも手で選んでいなければ、suggestPair と同じ。組がなければ両方未選択', () => {
    expect(selectPair(list, NONE)).toEqual({ baseId: 5, targetId: 8 })
    expect(selectPair([rec(2, A, 201), rec(1, A, 500)], NONE)).toEqual(NONE)
    expect(selectPair([], NONE)).toEqual(NONE)
  })

  it('比較先だけなら、基準はそれより古い同じリクエストの成功のうち最も新しいもの', () => {
    expect(selectPair(list, { baseId: null, targetId: 7 })).toEqual({ baseId: 6, targetId: 7 })
    expect(selectPair(list, { baseId: null, targetId: 4 })).toEqual({ baseId: 3, targetId: 4 })
    expect(selectPair(list, { baseId: null, targetId: 8 })).toEqual({ baseId: 5, targetId: 8 })
  })

  it('比較先が成功でも、それより古い同じリクエストの成功を基準にする', () => {
    expect(selectPair(list, { baseId: null, targetId: 6 })).toEqual({ baseId: 3, targetId: 6 })
  })

  it('比較先だけで、より古い同じリクエストの成功がなければ基準は未選択', () => {
    expect(selectPair(list, { baseId: null, targetId: 2 })).toEqual({ baseId: null, targetId: 2 })
    expect(selectPair(list, { baseId: null, targetId: 1 })).toEqual({ baseId: null, targetId: 1 })
  })

  it('基準だけなら、比較先は同じリクエストの失敗のうち最も新しいもの(基準より古くてもよい)', () => {
    expect(selectPair(list, { baseId: 3, targetId: null })).toEqual({ baseId: 3, targetId: 7 })
    expect(selectPair(list, { baseId: 7, targetId: null })).toEqual({ baseId: 7, targetId: 4 }) // 基準自身は除く
    expect(selectPair(list, { baseId: 5, targetId: null })).toEqual({ baseId: 5, targetId: 8 })
  })

  it('基準だけで、同じリクエストの失敗がなければ比較先は未選択', () => {
    expect(selectPair([rec(2, A, 201), rec(1, A, 200)], { baseId: 1, targetId: null })).toEqual({ baseId: 1, targetId: null })
    expect(selectPair([rec(2, A, 500), rec(1, B, 200)], { baseId: 1, targetId: null })).toEqual({ baseId: 1, targetId: null })
  })

  it('両方を手で選んだら、その2つ(一覧に関係なく)', () => {
    expect(selectPair(list, { baseId: 1, targetId: 8 })).toEqual({ baseId: 1, targetId: 8 })
  })
})
