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

import { firstCallLabel, foldMessage, inputDistance, isUnsupported, kindLabel, losesIdentifyingArguments, pairWarnings, recordsReset, ROLLBACK_INSIDE_SCRIPT, ROLLBACK_SCRIPT, selectPair, startedTransaction, stubTarget, suggestPair } from './recording'
import type { Difference } from './types'

describe('recording', () => {
  it('API が知らないパスだけを、記録に対応していない応答とみなす', () => {
    const http = (status: number, code: string) => ({ type: 'http' as const, status, error: { code, message: 'm' } })
    expect(isUnsupported(http(404, 'PATH_NOT_FOUND'))).toBe(true)
    expect(isUnsupported(http(404, 'UNKNOWN'))).toBe(false)
    expect(isUnsupported({ type: 'not-json', status: 404, snippet: '' })).toBe(false)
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
    expect(kindLabel('TYPE')).toBe('戻り値の型が違う')
    expect(kindLabel('NEW')).toBe('NEW')
  })

  it('取消しのスクリプトは5行で、tx を元の処理より先に取る', () => {
    const lines = ROLLBACK_SCRIPT.split('\n')
    expect(lines).toHaveLength(5)
    expect(lines[0]).toMatch(/^const tx = /)
    expect(lines[1]).toBe('const result = proceed()')
  })

  it('中で始まるトランザクションの取消しのスクリプトは、外側に作ったトランザクションの中で元の処理を動かす', () => {
    const lines = ROLLBACK_INSIDE_SCRIPT.split('\n').map((l) => l.replace(/\s*\/\/.*/, '').trim())
    expect(lines.slice(2)).toEqual([
      'new Template(manager).execute(tx => {', 'const result = proceed()', 'tx.flush()', 'tx.setRollbackOnly()', 'return result', '})',
    ])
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

describe('基準になる成功の優先順', () => {
  const fc = (arg: string) => ({ className: 'a.b.OrderService', method: 'place(java.lang.String)', arguments: [arg] })
  // stubbed が true のときは、結果を差し替えている(replaced も付く)。
  const rec = (id: number, status: number, arg?: string, stubbed = false, request = 'POST /api/orders') => ({
    id, startedAt: '2026-12-24T10:00:00+09:00', request, status, callCount: 1,
    ...(arg === undefined ? {} : { firstCall: fc(arg) }),
    ...(stubbed ? { stubbed: true, replaced: true } : {}),
  })
  const proceeded = (id: number, status: number, arg: string) => ({ ...rec(id, status, arg), stubbed: true, replaced: false })
  const NONE = { baseId: null, targetId: null }

  it('引数が同じスタブありは、引数が違うスタブなしより優先する', () => {
    const list = [rec(4, 500, '"A"'), rec(3, 201, '"B"'), rec(2, 201, '"A"', true)]
    expect(suggestPair(list)).toEqual({ baseId: 2, targetId: 4 })
    expect(selectPair(list, { baseId: null, targetId: 4 })).toEqual({ baseId: 2, targetId: 4 })
  })

  it('引数が同じなら、スタブで差し替えていないものを優先する', () => {
    const list = [rec(4, 500, '"A"'), rec(3, 201, '"A"', true), rec(2, 201, '"A"')]
    expect(suggestPair(list)).toEqual({ baseId: 2, targetId: 4 })
  })

  it('引数が違うものしかなければ、それを選ぶ。スタブなしが優先', () => {
    const list = [rec(4, 500, '"A"'), rec(3, 201, '"B"', true), rec(2, 201, '"C"')]
    expect(suggestPair(list)).toEqual({ baseId: 2, targetId: 4 })
    expect(suggestPair([rec(2, 500, '"A"'), rec(1, 201, '"B"', true)])).toEqual({ baseId: 1, targetId: 2 })
  })

  it('スタブは動いても結果を差し替えていなければ、スタブなしと同じ扱いにする', () => {
    // 古い #3 は差し替えなし、新しい #2 は差し替えあり
    expect(suggestPair([rec(4, 500, '"A"'), proceeded(3, 201, '"A"'), rec(2, 201, '"A"', true)])).toEqual({ baseId: 3, targetId: 4 })
    // 同順位なので新しいほう
    expect(suggestPair([rec(4, 500, '"A"'), proceeded(3, 201, '"A"'), rec(2, 201, '"A"')])).toEqual({ baseId: 3, targetId: 4 })
  })

  it('replaced のない古い応答では、stubbed を差し替えとみなす', () => {
    const legacy = { ...rec(3, 201, '"A"'), stubbed: true }
    expect(suggestPair([rec(4, 500, '"A"'), legacy, rec(2, 201, '"A"')])).toEqual({ baseId: 2, targetId: 4 })
  })

  it('rolledBack があっても、選ぶ記録と注意は変わらない', () => {
    const rolledBack = { ...rec(3, 201, '"A"'), rolledBack: true }
    const list = [rec(4, 500, '"A"'), rolledBack, rec(2, 201, '"A"')]
    expect(suggestPair(list)).toEqual({ baseId: 3, targetId: 4 })
    expect(pairWarnings(rolledBack, list[0]!)).toEqual({ argumentsDiffer: false, baseReplaced: false })
  })

  it('同順位なら新しいものを選ぶ', () => {
    expect(suggestPair([rec(4, 500, '"A"'), rec(3, 201, '"A"'), rec(2, 201, '"A"')])).toEqual({ baseId: 3, targetId: 4 })
    expect(suggestPair([rec(4, 500, '"A"'), rec(3, 201, '"B"', true), rec(2, 201, '"C"', true)])).toEqual({ baseId: 3, targetId: 4 })
  })

  it('引数だけでなく、クラスとメソッドも同じでなければ同じ呼出しとみなさない', () => {
    const other = { ...rec(3, 201, '"A"'), firstCall: { ...fc('"A"'), method: 'cancel(java.lang.String)' } }
    expect(suggestPair([rec(4, 500, '"A"'), other, rec(2, 201, '"A"', true)])).toEqual({ baseId: 2, targetId: 4 })
  })

  it('firstCall が両方になければ(古い対象アプリ)同じとみなし、今までどおり最も新しい成功を選ぶ', () => {
    expect(suggestPair([rec(3, 500), rec(2, 201), rec(1, 200)])).toEqual({ baseId: 2, targetId: 3 })
  })

  it('firstCall が片方だけにあれば、違うとみなす', () => {
    expect(suggestPair([rec(3, 500, '"A"'), rec(2, 201), rec(1, 201, '"A"')])).toEqual({ baseId: 1, targetId: 3 })
    expect(suggestPair([rec(3, 500), rec(2, 201, '"A"'), rec(1, 201)])).toEqual({ baseId: 1, targetId: 3 })
  })

  it('基準だけ選んだときの比較先は、最初の呼出しが同じ失敗、新しい失敗の順', () => {
    const list = [rec(5, 500, '"B"'), rec(4, 500, '"A"'), rec(3, 500, '"A"'), rec(2, 201, '"A"'), rec(1, 500, '"A"')]
    expect(selectPair(list, { baseId: 2, targetId: null })).toEqual({ baseId: 2, targetId: 4 })
    // 同じ引数の失敗がなければ、新しい失敗
    expect(selectPair([rec(3, 500, '"B"'), rec(2, 500, '"C"'), rec(1, 201, '"A"')], { baseId: 1, targetId: null }))
      .toEqual({ baseId: 1, targetId: 3 })
    // 基準自身は除く
    expect(selectPair([rec(2, 500, '"B"'), rec(1, 500, '"A"')], { baseId: 1, targetId: null })).toEqual({ baseId: 1, targetId: 2 })
    // firstCall がなければ今までどおり
    expect(selectPair([rec(3, 500), rec(2, 500), rec(1, 201)], { baseId: 1, targetId: null })).toEqual({ baseId: 1, targetId: 3 })
    expect(selectPair([], NONE)).toEqual(NONE)
  })
})

describe('引数の値の目印', () => {
  // values は「場所:値」。場所を略したものは、並びの位置を場所とする。
  const marks = (values: string[]) => values.map((v, i) => (v.includes(':') ? v : `${i}:${v}`))
  const rec = (id: number, status: number, values: string[], changing: string[] = [], replaced = false) => ({
    id, startedAt: '2026-12-24T10:00:00+09:00', request: 'POST /api/invitations', status, callCount: 1,
    // 追跡用の ID が混ざるので、最初の呼出しの引数は、いつも違う。
    firstCall: { className: 'a.b.InvitationService', method: 'invite(long)', arguments: [`${id}`] },
    inputs: { values: marks(values), changing: marks(changing) },
    ...(replaced ? { stubbed: true, replaced: true } : {}),
  })

  it('毎回変わる値が混ざっていても、値の違いが最も少ない成功を選ぶ。スタブの有無や新しさより優先する', () => {
    const list = [rec(4, 409, ['admin', 'frank'], ['t4']), rec(3, 201, ['admin', 'grace'], ['t3']), rec(2, 201, ['admin', 'frank', 'x'], ['t2'], true)]
    expect(suggestPair(list)).toEqual({ baseId: 2, targetId: 4 })
    expect(pairWarnings(list[2]!, list[0]!).argumentsDiffer).toBe(false)
    expect(pairWarnings(list[1]!, list[0]!).argumentsDiffer).toBe(true)
  })

  it('値の違いが同じなら、毎回変わりそうな値の近いもの、差し替えていないもの、新しいものの順に選ぶ', () => {
    const target = rec(9, 409, ['a'], ['token1', 'time9'])
    expect(suggestPair([target, rec(3, 201, ['a'], ['token2', 'time3']), rec(2, 201, ['a'], ['token1', 'time2'], true)])).toEqual({ baseId: 2, targetId: 9 })
    expect(suggestPair([target, rec(3, 201, ['a'], ['x'], true), rec(2, 201, ['a'], ['y'])])).toEqual({ baseId: 2, targetId: 9 })
    expect(suggestPair([target, rec(3, 201, ['a'], ['x']), rec(2, 201, ['a'], ['y'])])).toEqual({ baseId: 3, targetId: 9 })
  })

  it('途中で終わったために片方にない値と、失敗したときだけ動く処理の値は、違いに数えない', () => {
    expect(inputDistance(rec(2, 409, ['a'], ['t']), rec(1, 201, ['a', 'b', 'c'], ['t', 'u']))).toEqual([0, 0])
    expect(inputDistance(rec(2, 409, ['a', 'error:PENDING'], ['t']), rec(1, 201, ['a'], ['u']))).toEqual([0, 1])
    expect(inputDistance(rec(2, 409, ['a', 'b']), rec(1, 201, ['a', 'c']))).toEqual([1, 0])
  })

  it('同じ場所の値が1つもなければ、別の処理とみなす', () => {
    expect(inputDistance(rec(2, 409, ['ship:a', 'ship2:b']), rec(1, 201, ['place:a']))).toEqual([2, 0])
    const list = [rec(3, 409, ['ship:a']), rec(2, 201, ['place:a']), rec(1, 201, ['ship:a'])]
    expect(suggestPair(list)).toEqual({ baseId: 1, targetId: 3 })
    // 引数のない処理どうしは、違いがない。
    expect(inputDistance(rec(2, 409, []), rec(1, 201, []))).toEqual([0, 0])
  })

  it('基準だけを選んだときも、値の近い失敗を選ぶ', () => {
    const list = [rec(4, 409, ['grace']), rec(3, 409, ['frank']), rec(2, 409, ['frank']), rec(1, 201, ['frank'])]
    expect(selectPair(list, { baseId: 1, targetId: null })).toEqual({ baseId: 1, targetId: 3 })
  })

  it('片方に目印がなければ、最初の呼出しで見分ける', () => {
    const { inputs: _, ...old } = rec(1, 201, ['a'])
    expect(inputDistance(rec(2, 409, ['a']), old)).toEqual([1, 0])
    expect(inputDistance({ ...old, id: 2 }, old)).toEqual([0, 0])
  })
})

describe('recordsReset', () => {
  const rec = (id: number, startedAt = `t${id}`) => ({ id, startedAt, request: 'GET /x', status: 200, callCount: 0 })

  it('増えただけ、上限で古いものが押し出されただけ、同じ一覧なら false', () => {
    expect(recordsReset([], [rec(1)])).toBe(false)
    expect(recordsReset([rec(2), rec(1)], [rec(2), rec(1)])).toBe(false)
    expect(recordsReset([rec(2), rec(1)], [rec(3), rec(2)])).toBe(false)
    expect(recordsReset([rec(2), rec(1)], [rec(103), rec(102)])).toBe(false)
  })

  it('空になった、id が戻った、同じ id の開始時刻が違うなら true', () => {
    expect(recordsReset([rec(2), rec(1)], [])).toBe(true)
    expect(recordsReset([rec(3), rec(2)], [rec(1, 'new')])).toBe(true)
    expect(recordsReset([rec(2), rec(1)], [rec(3, 'n3'), rec(2, 'n2'), rec(1, 'n1')])).toBe(true)
  })
})

describe('losesIdentifyingArguments', () => {
  const rec = (id: number, no?: string) => ({
    id, startedAt: '', request: 'POST /api/orders', status: 201, callCount: 1,
    ...(no && { firstCall: { className: 'a.OrderService', method: 'place(java.lang.String)', arguments: [no] } }),
  })
  const side = (index: number, ...args: string[]) => ({ index, className: 'a.Gateway', method: 'charge(java.lang.String)', arguments: args })
  const cmp = (...differences: Difference[]) => ({ base: 1, target: 2, differences, rollbackPoints: [] })
  const charge = { kind: 'EXCEPTION', base: side(3, '"A-001"'), target: side(4, '"A-002"') }

  it('最初の呼出しと、その呼出しの、どちらの引数も違うときだけ true', () => {
    const different = [rec(2, '"A-002"'), rec(1, '"A-001"')]
    expect(losesIdentifyingArguments(cmp(charge), different, 3, 4)).toBe(true)
    // 呼出しの引数が同じなら、条件から外れるものがない。
    expect(losesIdentifyingArguments(cmp({ ...charge, target: side(4, '"A-001"') }), different, 3, 4)).toBe(false)
    // 同じ注文どうしで違うのは、日時のように毎回変わる引数。
    expect(losesIdentifyingArguments(cmp(charge), [rec(2, '"A-001"'), rec(1, '"A-001"')], 3, 4)).toBe(false)
  })

  it('押した呼出しの組を見る。記録や最初の呼出しが分からなければ、注意しない', () => {
    const different = [rec(2, '"A-002"'), rec(1, '"A-001"')]
    const same = { kind: 'VALUE', base: side(1, '"P002"'), target: side(1, '"P002"') }
    expect(losesIdentifyingArguments(cmp(same, charge), different, 1, 1)).toBe(false)
    expect(losesIdentifyingArguments(cmp(same, charge), different, 3, 4)).toBe(true)
    expect(losesIdentifyingArguments(cmp(charge), different, 3, 9)).toBe(false)
    expect(losesIdentifyingArguments(cmp(charge), [rec(2, '"A-002"')], 3, 4)).toBe(false)
    expect(losesIdentifyingArguments(cmp(charge), [rec(2), rec(1)], 3, 4)).toBe(false)
  })
})

describe('firstCallLabel と pairWarnings', () => {
  const base = { id: 1, startedAt: 'x', request: 'POST /a', status: 201, callCount: 1 }
  const fc = (arg: string) => ({ className: 'a.b.OrderService', method: 'place(java.lang.String, int)', arguments: [arg, '1'] })

  it('クラスは単純名、メソッドは引数の型を除き、引数は要約を , でつなぐ', () => {
    expect(firstCallLabel(fc('"A-001"'))).toBe('OrderService#place("A-001", 1)')
    expect(firstCallLabel({ className: 'Top', method: 'run()', arguments: [] })).toBe('Top#run()')
  })

  it('short なら、長い引数を1つずつ切り、後ろの引数も見えるようにする', () => {
    const c = { className: 'a.S', method: 'invite(long)', arguments: ['1', 'Origin{ip="127.0.0.1", traceId="0123456789abcdef"}', '"😀"'] }
    expect(firstCallLabel(c, true)).toBe('S#invite(1, Origin{ip="127.0.0.1", traceId="0123456…, "😀")')
    expect(firstCallLabel(c)).toBe(`S#invite(1, ${c.arguments[1]}, "😀")`)
    expect(firstCallLabel({ ...c, arguments: ['a'.repeat(40)] }, true)).toBe(`S#invite(${'a'.repeat(40)})`)
  })

  it('引数が違うとき、基準のスタブが動いたときだけ注意する。片方に firstCall がなければ引数は見ない', () => {
    const a = { ...base, firstCall: fc('"A"') }
    const b = { ...base, id: 2, firstCall: fc('"B"') }
    expect(pairWarnings(a, b)).toEqual({ argumentsDiffer: true, baseReplaced: false })
    expect(pairWarnings(a, { ...a, id: 2 })).toEqual({ argumentsDiffer: false, baseReplaced: false })
    expect(pairWarnings({ ...a, stubbed: true, replaced: true }, a)).toEqual({ argumentsDiffer: false, baseReplaced: true })
    // 差し替えていなければ注意しない。古い応答(replaced なし)は stubbed で見る
    expect(pairWarnings({ ...a, stubbed: true, replaced: false }, a).baseReplaced).toBe(false)
    expect(pairWarnings({ ...a, stubbed: true }, a).baseReplaced).toBe(true)
    expect(pairWarnings(a, { ...base, id: 2 }).argumentsDiffer).toBe(false)
    expect(pairWarnings(base, b).argumentsDiffer).toBe(false)
  })
})

describe('foldMessage', () => {
  it('200文字ちょうど(4行以内)は畳まず、1文字超えると先頭の160文字と「…」にする', () => {
    expect(foldMessage('a'.repeat(200))).toBeNull()
    expect(foldMessage('a'.repeat(201))).toBe(`${'a'.repeat(160)}…`)
  })

  it('4行ちょうどは畳まず、5行になると先頭の3行と「…」にする', () => {
    expect(foldMessage('1\n2\n3\n4')).toBeNull()
    expect(foldMessage('1\n2\n3\n4\n5')).toBe('1\n2\n3…')
  })

  it('行数だけが超えたときも、先頭の3行が160文字を超えるなら160文字までにする', () => {
    const line = 'b'.repeat(100)
    expect(foldMessage([line, line, line, 'x', 'y'].join('\n'))).toBe(`${[line, 'b'.repeat(59)].join('\n')}…`)
  })

  it('改行が CRLF でも行を数える', () => {
    expect(foldMessage('1\r\n2\r\n3\r\n4\r\n5')).toBe('1\n2\n3…')
  })

  it('文字数はコードポイントで数え、サロゲートペアの途中で切らない', () => {
    const emoji = '😀'
    expect(foldMessage(emoji.repeat(200))).toBeNull() // UTF-16 では400だが、コードポイントでは200
    expect(foldMessage(emoji.repeat(201))).toBe(`${emoji.repeat(160)}…`)
    const cut = foldMessage(`${'a'.repeat(159)}${emoji}${'c'.repeat(100)}`)!
    expect(cut).toBe(`${'a'.repeat(159)}${emoji}…`)
    expect(cut).not.toMatch(/[\ud800-\udbff](?![\udc00-\udfff])/)
  })

  it('空のメッセージは畳まない', () => {
    expect(foldMessage('')).toBeNull()
  })
})
