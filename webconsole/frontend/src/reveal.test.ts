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

import { reveal } from './reveal'

// jsdom には配置がないので、要素の位置と画面の高さを決めて確かめる。
const VIEWPORT = 800
const elAt = (top: number, bottom: number) => {
  const el = document.createElement('div')
  el.getBoundingClientRect = () => ({ top, bottom, height: bottom - top, left: 0, right: 0, width: 0, x: 0, y: top, toJSON() {} }) as DOMRect
  return el
}

let scrollBy: ReturnType<typeof vi.fn>
beforeEach(() => {
  scrollBy = vi.fn()
  vi.stubGlobal('scrollBy', scrollBy)
  vi.stubGlobal('innerHeight', VIEWPORT)
})
afterEach(() => vi.unstubAllGlobals())

describe('reveal', () => {
  it('全体が画面に収まっていれば、何もしない', () => {
    reveal(elAt(100, 700))
    reveal(elAt(0, VIEWPORT))
    expect(scrollBy).not.toHaveBeenCalled()
  })

  it('要素がなければ、何もしない', () => {
    reveal(null)
    expect(scrollBy).not.toHaveBeenCalled()
  })

  it('下にはみ出していれば、全体が見えるまで下へ動かす(下にも余白 12px)', () => {
    reveal(elAt(500, 950))
    expect(scrollBy).toHaveBeenCalledWith({ top: 162, behavior: 'smooth' })
  })

  it('画面より高い要素は、上端が画面の上端(余白 12px)に着くまでで止める', () => {
    reveal(elAt(300, 1500))
    expect(scrollBy).toHaveBeenCalledWith({ top: 288, behavior: 'smooth' })
  })

  it('上端がすでに余白より上にあれば、下へはみ出していても、それ以上は動かさない', () => {
    reveal(elAt(5, 1500))
    expect(scrollBy).not.toHaveBeenCalled()
  })

  it('上にはみ出していれば、上端が見えるまで戻す', () => {
    reveal(elAt(-200, 300))
    expect(scrollBy).toHaveBeenCalledWith({ top: -212, behavior: 'smooth' })
  })

  it('画面より高く、上にもはみ出している要素は、上端が見えるまで戻す', () => {
    reveal(elAt(-100, 1500))
    expect(scrollBy).toHaveBeenCalledWith({ top: -112, behavior: 'smooth' })
  })

  it('動きを減らす設定のときは、滑らかにしない', () => {
    vi.stubGlobal('matchMedia', (q: string) => ({ matches: q.includes('reduce') }))
    reveal(elAt(500, 950))
    expect(scrollBy).toHaveBeenCalledWith({ top: 162, behavior: 'auto' })
  })

  it('matchMedia がなくても落ちない', () => {
    vi.stubGlobal('matchMedia', undefined)
    expect(() => reveal(elAt(500, 950))).not.toThrow()
    expect(scrollBy).toHaveBeenCalledTimes(1)
  })

  it('フォーカスは動かさない', () => {
    const input = document.createElement('input')
    document.body.append(input)
    input.focus()
    reveal(elAt(500, 950))
    expect(document.activeElement).toBe(input)
    input.remove()
  })
})
