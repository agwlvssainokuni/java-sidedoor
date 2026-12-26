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

import { act, fireEvent, render, screen, within } from '@testing-library/react'
import { EditorView } from '@codemirror/view'
import { App } from './App'
import { type FakeServer, installFakeServer } from './testing/fakeServer'
import { deferred, flush, list, meth, panel, stubEditor, tick, typeClass, useTimers } from './testing/helpers'

// 名前を付けたスタブ。時間は setTimeout だけを偽物にして進める(応答の処理は実時間のまま)。
const SS = 'app.Svc'
const A = 'a()'
const B = 'b()'

let server: FakeServer

beforeEach(() => {
  useTimers()
  server = installFakeServer()
})
afterEach(() => {
  vi.useRealTimers()
  vi.unstubAllGlobals()
  vi.restoreAllMocks()
})

const nameBox = () => screen.getByLabelText('スタブの名前(任意)') as HTMLInputElement
const statuses = () => within(panel()).getAllByRole('status').map((x) => x.textContent).join(' | ')

/** クラスとメソッドを選んで、スタブのタブを開く。 */
async function open(method = A) {
  render(<App />)
  await flush()
  typeClass(SS)
  fireEvent.blur(screen.getByLabelText('クラス'))
  await flush()
  fireEvent.change(meth(), { target: { value: method } })
  await flush()
  fireEvent.click(screen.getByRole('tab', { name: 'スタブ' }))
  await flush()
}
const typeName = (v: string) => fireEvent.change(nameBox(), { target: { value: v } })
const nameIs = async (v: string) => {
  typeName(v)
  await flush()
}
const typeScript = async (text: string) => {
  const view = EditorView.findFromDOM(stubEditor())!
  await act(async () => view.dispatch({ changes: { from: 0, to: view.state.doc.length, insert: text } }))
}
const click = async (name: string | RegExp) => {
  fireEvent.click(within(panel()).getByRole('button', { name }))
  await flush()
}
const pick = async (name: RegExp) => {
  fireEvent.click(within(list()).getByRole('button', { name }))
  await flush()
}

describe('名前を付けたスタブの登録・解除', () => {
  it('前後の空白を除いた名前で登録し、解除する', async () => {
    await open()
    await typeScript('9')
    await nameIs('  x  ')
    await click('登録')
    expect(server.calls.find((c) => c.key === 'PUT /stub')?.params.get('name')).toBe('x')
    expect(server.stubs).toEqual([{ className: SS, method: A, name: 'x', script: '9' }])
    expect(statuses()).toContain('登録しました。')
    expect(within(list()).getByText(/^a\(\)@x/)).toBeInTheDocument()
    await click('解除')
    expect(server.calls.find((c) => c.key === 'DELETE /stub')?.params.get('name')).toBe('x')
    expect(server.stubs).toEqual([])
    expect(statuses()).toContain('解除しました。')
  })

  it('名前が空なら、要求に name を付けない', async () => {
    await open()
    await typeScript('9')
    await nameIs('   ')
    await click('登録')
    await click('解除')
    const calls = server.calls.filter((c) => c.path === '/stub')
    expect(calls.map((c) => c.method)).toEqual(['PUT', 'DELETE'])
    for (const c of calls) expect(c.params.has('name')).toBe(false)
  })

  it('名前だけが違うスタブを取り違えない(登録状況、文言、解除)', async () => {
    server.stubs = [
      { className: SS, method: A, script: '1' },
      { className: SS, method: A, name: 'x', script: '2' },
    ]
    await open()
    await typeScript('1')
    expect(statuses()).toContain('エディタの内容と同じです。')
    await nameIs('x')
    expect(statuses()).toContain('エディタの内容と異なります。')
    await click('登録') // x を 1 に置き換える。名前なしは変わらない
    expect(server.stubs).toEqual([
      { className: SS, method: A, script: '1' },
      { className: SS, method: A, name: 'x', script: '1' },
    ])
    await nameIs('y')
    expect(statuses()).toContain('この対象のスタブは登録されていません。')
    expect(statuses()).not.toContain('登録しました。') // x の結果を y に出さない
    await nameIs('x')
    await click('解除')
    expect(server.stubs).toEqual([{ className: SS, method: A, script: '1' }])
  })

  it('サーバが名前を断ったら、その失敗を示す', async () => {
    await open()
    await typeScript('9')
    await nameIs('a/b')
    await click('登録')
    expect(within(panel()).getByText(/name が使えません: a\/b/)).toBeInTheDocument()
    expect(server.stubs).toEqual([])
  })
})

describe('名前の持ち主', () => {
  it('メソッドを替えると名前が消え、戻っても出ない', async () => {
    await open()
    await nameIs('x')
    fireEvent.change(meth(), { target: { value: B } })
    await flush()
    expect(nameBox().value).toBe('')
    fireEvent.change(meth(), { target: { value: A } })
    await flush()
    expect(nameBox().value).toBe('')
    await typeScript('9')
    await click('登録')
    expect(server.stubs[0]?.name).toBeUndefined()
  })

  it('一覧から選ぶと、クラス、メソッド、名前、スクリプトが入り、その名前の登録状況を示す', async () => {
    server.stubs = [
      { className: SS, method: A, script: '1' },
      { className: SS, method: A, name: 'x', script: '5' },
    ]
    await open()
    await nameIs('zzz')
    expect(statuses()).toContain('この対象のスタブは登録されていません。')
    await pick(/^\d a\(\)@x/)
    expect(nameBox().value).toBe('x')
    expect((screen.getByLabelText('クラス') as HTMLInputElement).value).toBe(SS)
    expect(EditorView.findFromDOM(stubEditor())!.state.doc.toString()).toBe('5')
    expect(statuses()).toContain('エディタの内容と同じです。')
    await pick(/^\d a\(\)app/)
    expect(nameBox().value).toBe('')
    expect(EditorView.findFromDOM(stubEditor())!.state.doc.toString()).toBe('1')
  })
})

describe('名前を打つときの登録状況', () => {
  it('打つたびに、待たずにその名前の登録状況を示す。要求は送らない', async () => {
    server.stubs = [{ className: SS, method: A, name: 'ab', script: '1' }]
    await open()
    const n = server.calls.length
    typeName('a')
    expect(statuses()).toContain('この対象のスタブは登録されていません。')
    typeName('ab')
    expect(statuses()).toContain('登録済み')
    typeName('abc')
    expect(statuses()).toContain('この対象のスタブは登録されていません。')
    await tick(1000)
    expect(server.calls.length).toBe(n)
  })

  it('打ってすぐ「登録」を押しても、入力した名前で登録する', async () => {
    await open()
    await typeScript('9')
    typeName('x')
    await click('登録')
    expect(server.stubs).toEqual([{ className: SS, method: A, name: 'x', script: '9' }])
    expect(statuses()).toContain('登録済み')
    expect(statuses()).toContain('エディタの内容と同じです。')
  })

  it('一覧の応答を待つ間に名前を替えても、届いた一覧から、いまの名前のものを示す', async () => {
    await open()
    server.stubs = [{ className: SS, method: B, name: 'x', script: 'old' }]
    const g = deferred()
    server.gate['GET /stubs'] = g.p
    fireEvent.change(meth(), { target: { value: B } }) // 応答が遅れる
    await nameIs('x')
    await nameIs('xy')
    g.release()
    await flush()
    expect(statuses()).toContain('この対象のスタブは登録されていません。')
    expect(statuses()).not.toContain('登録済み')
    await nameIs('x')
    expect(statuses()).toContain('登録済み')
  })
})

describe('スタブ一覧の名前と番号', () => {
  const items = () => within(list()).getAllByRole('listitem').map((x) => x.textContent)

  it('同じメソッドが2つ以上あるときだけ、動く順の番号と説明を出す', async () => {
    server.stubs = [
      { className: SS, method: A, name: 'p', script: '1' },
      { className: SS, method: A, script: '2' },
      { className: SS, method: B, script: '3' },
    ]
    await open()
    const [first, second, third] = within(list()).getAllByRole('listitem')
    expect(first!.textContent).toMatch(/^1\s*a\(\)@p/)
    expect(second!.textContent).toMatch(/^2\s*a\(\)(?!@)/)
    expect(third!.textContent).toMatch(/^b\(\)/)
    expect(within(third!).queryByText(/^\d$/)).not.toBeInTheDocument()
    expect(within(list()).getByText('番号は、同じメソッドのスタブが動く順です。')).toBeInTheDocument()
  })

  it('登録し直しても、取り直した一覧が届く前から、番号は変わらない', async () => {
    server.stubs = [
      { className: SS, method: A, name: 'p', script: '1' },
      { className: SS, method: A, script: '2' },
    ]
    await open()
    await nameIs('p')
    await typeScript('9')
    server.gate['GET /stubs'] = deferred().p
    await click('登録')
    expect(statuses()).toContain('登録しました。')
    expect(items().map((t) => t!.slice(0, 6))).toEqual(['1 a()@', '2 a()a'])
  })

  it('1つずつなら、番号も説明も出さない', async () => {
    server.stubs = [
      { className: SS, method: A, name: 'p', script: '1' },
      { className: SS, method: B, script: '3' },
    ]
    await open()
    expect(items().join('|')).not.toMatch(/\d@|^\d/)
    expect(within(list()).queryByText(/番号は/)).not.toBeInTheDocument()
  })

  it('選択中の表示と解除は、名前まで含めて対象にする', async () => {
    server.stubs = [
      { className: SS, method: A, name: 'p', script: '1' },
      { className: SS, method: A, script: '2' },
    ]
    await open()
    await nameIs('p')
    const [p, none] = within(list()).getAllByRole('button', { name: /^a\(\)|^1|^2/ })
    expect(p).toHaveAttribute('aria-current', 'true')
    expect(none).not.toHaveAttribute('aria-current')
    fireEvent.click(within(list()).getByRole('button', { name: '解除: Svc#a()@p' }))
    await flush()
    expect(server.stubs).toEqual([{ className: SS, method: A, script: '2' }])
    expect(server.calls.find((c) => c.key === 'DELETE /stub')?.params.get('name')).toBe('p')
    expect(screen.getByText('a()@p を解除しました。')).toBeInTheDocument()
    // 解除したのは選択中の p なので、登録状況も「未登録」になる
    expect(statuses()).toContain('この対象のスタブは登録されていません。')
  })
})

describe('保存するファイル名', () => {
  let saved: string | undefined
  beforeEach(() => {
    saved = undefined
    URL.createObjectURL = vi.fn(() => 'blob:x')
    URL.revokeObjectURL = vi.fn()
    vi.spyOn(HTMLAnchorElement.prototype, 'click').mockImplementation(function (this: HTMLAnchorElement) {
      saved = this.download
    })
  })

  it('スタブは名前があれば <メソッド>@<名前>.js、なければ <メソッド>.js', async () => {
    await open()
    await click('保存')
    expect(saved).toBe('a().js')
    await nameIs(' x ')
    expect(within(panel()).getByText('a()@x.js')).toBeInTheDocument()
    await click('保存')
    expect(saved).toBe('a()@x.js')
  })

  it('呼出しのタブは、名前があっても変えない', async () => {
    await open()
    await nameIs('x')
    fireEvent.click(screen.getByRole('tab', { name: '呼出し' }))
    await flush()
    fireEvent.click(within(document.getElementById('op-panel-invoke')!).getByRole('button', { name: '保存' }))
    expect(saved).toBe('a().js')
  })

  it('まとめて保存の説明に、名前のときの付け方を示す', async () => {
    server.stubs = [{ className: SS, method: A, script: '1' }]
    await open()
    expect(within(list()).getByText('<メソッド>@<名前>.js')).toBeInTheDocument()
  })
})

describe('名前の入力欄', () => {
  it('ラベルと結び付き、説明を aria-describedby で示す', async () => {
    await open()
    const hint = document.getElementById(nameBox().getAttribute('aria-describedby')!)
    expect(hint?.textContent).toContain('名前の順に動き、proceed() で次へ進みます。名前のないものは最後です。')
    expect(within(panel()).getByText(/次のスタブか元の処理は/)).toBeInTheDocument()
  })
})
