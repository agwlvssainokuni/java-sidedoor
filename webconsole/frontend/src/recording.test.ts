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

import { firstCallLabel, foldMessage, kindLabel, recordNo, recordsReset, ROLLBACK_INSIDE_SCRIPT, ROLLBACK_SCRIPT, selectPair, startedTransaction, stubTarget } from './recording'
import type { RecordCall } from './types'

/** 比較の片側の呼出し。 */
const call = (index: number, className: string, method: string): RecordCall => ({
  index, depth: 0, className, method, arguments: [], outcome: 'RETURNED',
})

describe('recording', () => {
  it('トランザクションを始めた呼出しは、transaction がクラス名.メソッド名と一致する', () => {
    const c = { className: 'a.B', method: 'save(java.lang.String)' }
    expect(startedTransaction({ ...c, transaction: 'a.B.save' })).toBe(true)
    expect(startedTransaction({ ...c, transaction: 'a.B.register' })).toBe(false)
    expect(startedTransaction(c)).toBe(false)
  })

  it('スタブの対象は、両側があれば比較先、なければ基準。method が略されていれば null', () => {
    const b = call(0, 'a.B', 'x()')
    const t = call(0, 'a.C', 'y()')
    expect(stubTarget(b, t)).toEqual({ className: 'a.C', method: 'y()' })
    expect(stubTarget(b, undefined)).toEqual({ className: 'a.B', method: 'x()' })
    expect(stubTarget(undefined, undefined)).toBeNull()
  })

  it('kind の日本語', () => {
    expect(kindLabel('EXCEPTION')).toBe('例外が違う')
    expect(kindLabel('TYPE')).toBe('戻り値の型が違う')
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

describe('recordNo', () => {
  it('id の下5桁を # をつけて示す。先頭の0は落とす', () => {
    expect(recordNo(176675234500012)).toBe('#12')
    expect(recordNo(176675234500000)).toBe('#0')
    expect(recordNo(176675234512345)).toBe('#12345')
    expect(recordNo(7)).toBe('#7')
  })
})

describe('selectPair', () => {
  const rec = (id: number, extra: { suggestedBase?: number; suggestedTarget?: number } = {}) => ({
    id, startedAt: 'x', request: 'GET /x', status: 200, callCount: 1, ...extra,
  })
  const NONE = { baseId: null, targetId: null }
  const list = [rec(4, { suggestedBase: 2 }), rec(3), rec(2, { suggestedTarget: 4 }), rec(1)]

  it('どちらも手で選んでいなければ、サーバが勧める組。なければ両方未選択', () => {
    expect(selectPair(list, NONE, { base: 2, target: 4 })).toEqual({ baseId: 2, targetId: 4 })
    expect(selectPair(list, NONE)).toEqual(NONE)
  })

  it('比較先だけなら、基準はその記録の suggestedBase。なければ未選択', () => {
    expect(selectPair(list, { baseId: null, targetId: 4 }, { base: 1, target: 3 })).toEqual({ baseId: 2, targetId: 4 })
    expect(selectPair(list, { baseId: null, targetId: 3 })).toEqual({ baseId: null, targetId: 3 })
    expect(selectPair(list, { baseId: null, targetId: 99 })).toEqual({ baseId: null, targetId: 99 })
  })

  it('基準だけなら、比較先はその記録の suggestedTarget。なければ未選択', () => {
    expect(selectPair(list, { baseId: 2, targetId: null }, { base: 1, target: 3 })).toEqual({ baseId: 2, targetId: 4 })
    expect(selectPair(list, { baseId: 3, targetId: null })).toEqual({ baseId: 3, targetId: null })
  })

  it('両方を手で選んだら、その2つ', () => {
    const both = { baseId: 1, targetId: 3 }
    expect(selectPair(list, both, { base: 2, target: 4 })).toBe(both)
  })
})

describe('recordsReset', () => {
  const rec = (id: number) => ({ id, startedAt: 'x', request: 'GET /x', status: 200, callCount: 0 })

  it('増えただけ、上限で古いものが押し出されただけ、同じ一覧なら false', () => {
    expect(recordsReset([], [rec(1)])).toBe(false)
    expect(recordsReset([rec(2), rec(1)], [rec(2), rec(1)])).toBe(false)
    expect(recordsReset([rec(2), rec(1)], [rec(3), rec(2)])).toBe(false)
    expect(recordsReset([rec(2), rec(1)], [rec(103), rec(102), rec(2)])).toBe(false)
    expect(recordsReset([rec(3), rec(2)], [rec(1)])).toBe(false)
  })

  it('前の一覧の最も新しい記録以前のものが、1件も残っていないなら true', () => {
    expect(recordsReset([rec(2), rec(1)], [])).toBe(true)
    expect(recordsReset([rec(3), rec(2)], [rec(104), rec(103)])).toBe(true)
  })
})

describe('firstCallLabel', () => {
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
