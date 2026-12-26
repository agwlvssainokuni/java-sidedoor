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

import { classCandidates, methodLabel, stubKey, toShortMethod } from './targets'

describe('targets', () => {
  it('フレームワークのクラスを後ろに回し、重複を除く', () => {
    const r = classCandidates([
      { beanName: 'a', className: 'org.springframework.Foo' },
      { beanName: 'b', className: 'app.Svc' },
      { beanName: 'c', className: 'app.Svc' },
      { beanName: 'd', className: 'app.Other' },
    ])
    expect(r.map((b) => b.className)).toEqual(['app.Svc', 'app.Other', 'org.springframework.Foo'])
  })

  it('正規の表記を単純名にする', () => {
    expect(toShortMethod('f(java.lang.String[],a.b.Outer$Inner,int)')).toBe('f(String[],Inner,int)')
  })

  it('スタブのキーは、入れ子のクラスの書き方の違いを同じとみなし、名前の違いは区別する', () => {
    expect(stubKey('a.B.C', 'f()')).toBe(stubKey('a.B$C', 'f()'))
    expect(stubKey('a.B', 'f()', 'x')).not.toBe(stubKey('a.B', 'f()'))
  })

  it('選択肢には、実際の型があれば引数の後ろに添え、戻り値は実際の型で示す', () => {
    const m = { method: 'f(java.lang.Object,int)', shortMethod: 'f(Object,int)', returnType: 'java.util.List', declaringClass: 'app.Svc' }
    expect(methodLabel(m)).toBe('f(Object,int) → List')
    expect(methodLabel({ ...m, actualMethod: 'f(Item[],int)' })).toBe('f(Object,int) [実際の型: Item[],int] → List')
    expect(methodLabel({ ...m, actualMethod: 'f(Item[],int)', actualReturnType: 'List<Item>' })).toBe('f(Object,int) [実際の型: Item[],int] → List<Item>')
  })
})
