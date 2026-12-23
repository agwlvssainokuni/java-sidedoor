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

import { isUnsupported, kindLabel, ROLLBACK_SCRIPT, startedTransaction, stubTarget } from './recording'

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
