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

import { findContinuations } from './continuation'

const lines = (script: string) => findContinuations(script).map((c) => [c.previous, c.line, c.opener])

/** 改行を空白に替えても構文として正しければ、実際の JavaScript は続きとして読む。 */
const engineJoins = (script: string) => {
  const i = script.lastIndexOf('\n')
  try {
    new Function(`${script.slice(0, i)} ${script.slice(i + 1)}`)
    return true
  } catch {
    return false
  }
}

describe('findContinuations', () => {
  it.each([
    ['オブジェクトを返す', 'const stock = proceed()\n({unitPrice: 1})', '('],
    ['引数の配列', 'const a = {b: 1}\n[a, 2]', '['],
    ['テンプレートリテラル', 'proceed()\n`x`', '`'],
    ['関数式', 'const f = function () {}\n(f)', '('],
    ['式を本体にしたアロー関数', 'const f = () => x\n(f)', '('],
    ['new', 'const a = new Foo\n(1)', '('],
  ])('続きとして読まれる: %s', (_, script, opener) => {
    expect(lines(script)).toEqual([[1, 2, opener]])
    expect(engineJoins(script)).toBe(true)
  })

  it.each([
    ['本体が { } のアロー関数', 'const f = () => {}\n(f)'],
    ['本体が { } のアロー関数と [', 'const f = async () => {}\n[f]'],
    ['後置の ++', 'let x = 1; x++\n(x)'],
    ['let だけの宣言', 'let a\n(a)'],
  ])('別の文になるので、知らせない: %s', (_, script) => {
    expect(lines(script)).toEqual([])
    expect(engineJoins(script)).toBe(false)
  })

  it.each([
    ['; がある', 'const stock = proceed();\n({unitPrice: 1})'],
    ['間に ; だけの行がある', 'const a = 1\n;\n[a]'],
    ['引数を改行して書く', 'f(\n  1,\n  (2),\n)'],
    ['. と ?. で続ける', 'a\n  .b()\n  ?.(1)'],
    ['条件の次の行', 'if (x)\n  (y)'],
    ['関数の宣言の後', 'function f() {}\n(f)'],
    ['文字列とコメントの中', "const s = `\n(`\n// a\n// (b)\n/*\n[c]\n*/\ns"],
    ['空', ''],
  ])('知らせない: %s', (_, script) => {
    expect(lines(script)).toEqual([])
  })

  it('コメントや空行をはさんでも、前の文が終わっている行を示す', () => {
    expect(lines('const o = {\n  a: 1,\n}  // 値\n\n// 返す\n  (o)')).toEqual([[3, 6, '(']])
  })

  it('複数あれば、行の順に示す', () => {
    expect(lines('const a = f()\n(1)\n[2]')).toEqual([[1, 2, '('], [2, 3, '[']])
  })

  it('入力の途中の、閉じていないスクリプトでも落ちない', () => {
    expect(lines('const stock = proceed()\n({unitPrice:')).toEqual([[1, 2, '(']])
    expect(() => findContinuations('((([[[`${')).not.toThrow()
  })
})
