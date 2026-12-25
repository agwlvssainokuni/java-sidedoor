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

import { act, fireEvent, render, screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { EditorView } from '@codemirror/view'
import { App } from './App'

// 応答の遅れや順序の入れ替わりで、表示が食い違わないことの確認。
// サーバは要求の時点で処理し、応答だけを gate で遅らせる。
const SS = 'app.Svc'
const A = 'a()'
const B = 'b()'
const json = (status: number, body: unknown) =>
  new Response(JSON.stringify(body), { status, headers: { 'Content-Type': 'application/json' } })
type Stub = { className: string; method: string; script: string }

let stubs: Stub[]
let calls: string[]
let bodies: any[]
let gate: Record<string, Promise<void> | undefined>
let down: boolean
// 中断しても応答が届いてしまう状況(中断の直前に届いた応答など)を再現する。
let ignoreAbort: boolean
const deferred = () => {
  let release!: () => void
  const p = new Promise<void>((r) => (release = r))
  return { p, release }
}
const settle = () => act(async () => { await new Promise((r) => setTimeout(r, 25)) })

beforeEach(() => {
  stubs = []
  calls = []
  bodies = []
  gate = {}
  down = false
  ignoreAbort = false
  vi.stubGlobal('fetch', vi.fn(async (url: string, init?: RequestInit) => {
    const u = new URL(url, 'http://x')
    const key = `${init?.method ?? 'GET'} ${u.pathname.replace('/sidedoor/v1', '')}`
    calls.push(key)
    if (init?.body) bodies.push(JSON.parse(init.body as string))
    if (down) return json(502, { code: 'BACKEND_UNAVAILABLE', message: 'down' })
    const cn = u.searchParams.get('className')
    const m = u.searchParams.get('method')
    const compute = () => {
      switch (key) {
        case 'GET /beans': return json(200, { beans: [{ beanName: 'svc', className: SS }] })
        case 'GET /methods': return json(200, { methods: (cn === 'app.Other' ? ['c()'] : [A, B]).map((x) => ({ method: x, shortMethod: x, returnType: 'int', declaringClass: cn })) })
        case 'GET /stubs': return json(200, { stubs: [...stubs] })
        case 'GET /stub': { const s = stubs.find((x) => x.className === cn && x.method === m); return s ? json(200, s) : json(404, { code: 'STUB_NOT_FOUND', message: 'none' }) }
        case 'PUT /stub': { const s = { className: cn!, method: m!, script: JSON.parse(init!.body as string).script }; stubs = [...stubs.filter((x) => x.method !== m), s]; return json(200, s) }
        case 'DELETE /stub': { const n = stubs.length; stubs = stubs.filter((x) => !(x.className === cn && x.method === m)); return json(200, { removed: n - stubs.length }) }
        case 'DELETE /stubs': { const n = stubs.length; stubs = []; return json(200, { removed: n }) }
        case 'POST /invocations': return json(200, { outcome: 'RETURNED', className: cn ?? SS, method: A, text: '7' })
      }
      return json(404, { code: 'X', message: key })
    }
    const res = compute()
    const gk = `${key} ${m ?? ''}`.trim()
    const g = gate[gk]
    delete gate[gk] // 一度だけ遅らせる
    if (g) await g
    if (init?.signal?.aborted && !ignoreAbort) throw new DOMException('aborted', 'AbortError')
    return res
  }))
})
afterEach(() => vi.unstubAllGlobals())

const cls = () => screen.getByLabelText('クラス')
const meth = () => screen.getByLabelText('メソッド')
const panel = () => document.getElementById('op-panel-stub')!
const statuses = () => within(panel()).getAllByRole('status').map((x) => x.textContent).join(' | ')
const list = () => screen.getByRole('region', { name: 'スタブ一覧' })
const stubEditor = () => screen.getByRole('textbox', { name: '戻り値のスクリプト' })

async function open(user: ReturnType<typeof userEvent.setup>, m: string) {
  await user.type(cls(), SS)
  await user.tab()
  await screen.findByRole('option', { name: /^a\(\)/ })
  await user.selectOptions(meth(), m)
}
async function typeStub(user: ReturnType<typeof userEvent.setup>, text: string) {
  await user.click(screen.getByRole('tab', { name: 'スタブ' }))
  await user.click(stubEditor())
  await user.keyboard(text)
}

/** 入力がボタンに反映されるのを待ってから、登録する。 */
async function register(user: ReturnType<typeof userEvent.setup>) {
  await waitFor(() => expect(screen.getByRole('button', { name: '登録' })).toHaveAttribute('aria-disabled', 'false'))
  await user.click(screen.getByRole('button', { name: '登録' }))
}

describe('操作中の対象の切替え', () => {
  it('登録の応答待ちに対象を切り替えても、新しい対象に前の結果を出さない', async () => {
    const user = userEvent.setup()
    render(<App />)
    await open(user, A)
    await typeStub(user, '111')
    const g = deferred()
    gate['PUT /stub a()'] = g.p
    await register(user)
    await user.selectOptions(meth(), B)
    await within(panel()).findByText('この対象のスタブは登録されていません。')
    g.release()
    await settle()
    expect(statuses()).not.toMatch(/登録済み|登録しました/)
    await user.selectOptions(meth(), A) // 戻れば、A の登録は確認し直した結果として出る
    await within(panel()).findByText('登録済み')
  })

  it('解除の応答待ちに対象を切り替えても、新しい対象に前の結果を出さない', async () => {
    stubs = [{ className: SS, method: A, script: '1' }]
    const user = userEvent.setup()
    render(<App />)
    await user.click(await within(list()).findByRole('button', { name: /^a\(\)/ }))
    await within(panel()).findByText('登録済み')
    const g = deferred()
    gate['DELETE /stub a()'] = g.p
    await user.click(screen.getByRole('button', { name: '解除' }))
    await user.selectOptions(meth(), B)
    await within(panel()).findByText('この対象のスタブは登録されていません。')
    g.release()
    await settle()
    expect(statuses()).not.toMatch(/解除しました/)
  })

  it('一覧からの解除待ちに対象を切り替えても、新しい対象の登録状況を壊さない', async () => {
    stubs = [{ className: SS, method: A, script: '1' }, { className: SS, method: B, script: '2' }]
    const user = userEvent.setup()
    render(<App />)
    await user.click(await within(list()).findByRole('button', { name: /^a\(\)/ }))
    await within(panel()).findByText('登録済み')
    const g = deferred()
    gate['DELETE /stub a()'] = g.p
    await user.click(within(list()).getByRole('button', { name: '解除: Svc#a()' }))
    await user.click(within(list()).getByRole('button', { name: /^b\(\)/ }))
    await within(panel()).findByText('登録済み')
    g.release()
    await settle()
    expect(meth()).toHaveValue(B)
    expect(within(panel()).getByText('登録済み')).toBeInTheDocument()
  })

  it('一覧から解除したら、タブに残っていた「登録しました。」を消す', async () => {
    const user = userEvent.setup()
    render(<App />)
    await open(user, A)
    await typeStub(user, '1')
    await register(user)
    await screen.findByText('登録しました。')
    await user.click(await screen.findByRole('button', { name: '解除: Svc#a()' }))
    await screen.findByText(/を解除しました/)
    expect(screen.queryByText('登録しました。')).toBeNull()
    expect(within(panel()).getByText('この対象のスタブは登録されていません。')).toBeInTheDocument()
  })
})

describe('登録状況の確認', () => {
  it('確認(GET /stub)の古い応答が、登録後の状態を上書きしない', async () => {
    ignoreAbort = true
    const user = userEvent.setup()
    render(<App />)
    await typeStub(user, '111')
    const g = deferred()
    gate['GET /stub a()'] = g.p
    await open(user, A)
    await register(user)
    await screen.findByText('登録しました。')
    g.release()
    await settle()
    expect(within(panel()).queryByText('この対象のスタブは登録されていません。')).toBeNull()
    expect(within(panel()).getByText('登録済み')).toBeInTheDocument()
  })

  it('確認の古い応答が、別の対象に切り替えたあとの表示を上書きしない', async () => {
    ignoreAbort = true
    stubs = [{ className: SS, method: A, script: '1' }]
    const user = userEvent.setup()
    render(<App />)
    await user.click(screen.getByRole('tab', { name: 'スタブ' }))
    const g = deferred()
    gate['GET /stub a()'] = g.p
    await open(user, A)
    await user.selectOptions(meth(), B)
    await within(panel()).findByText('この対象のスタブは登録されていません。')
    g.release()
    await settle()
    expect(within(panel()).queryByText('登録済み')).toBeNull()
  })

  it('一覧の再読込みで、選択中の対象の登録状況も更新する', async () => {
    stubs = [{ className: SS, method: A, script: '1' }]
    const user = userEvent.setup()
    render(<App />)
    await user.click(await within(list()).findByRole('button', { name: /^a\(\)/ }))
    await within(panel()).findByText('登録済み')
    stubs = []
    await user.click(within(list()).getByRole('button', { name: '再読込み' }))
    await within(list()).findByText('登録済みのスタブはありません。')
    await within(panel()).findByText('この対象のスタブは登録されていません。')
  })

  it('一覧の古い応答が、新しい応答を上書きしない', async () => {
    ignoreAbort = true
    stubs = [{ className: SS, method: A, script: 'old' }]
    const g = deferred()
    gate['GET /stubs'] = g.p
    const user = userEvent.setup()
    render(<App />)
    await waitFor(() => expect(calls.filter((c) => c === 'GET /stubs')).toHaveLength(1))
    stubs = [{ className: SS, method: B, script: 'new' }]
    await user.click(within(list()).getByRole('button', { name: '再読込み' }))
    await within(list()).findByText('b()')
    g.release()
    await settle()
    expect(within(list()).queryByText('a()')).toBeNull()
    expect(within(list()).getByText('b()')).toBeInTheDocument()
  })

  it('対象を選んだだけでは、エディタのスクリプトを書き換えない', async () => {
    stubs = [{ className: SS, method: A, script: '1' }, { className: SS, method: B, script: '2' }]
    const user = userEvent.setup()
    render(<App />)
    await user.click(screen.getByRole('tab', { name: 'スタブ' }))
    await open(user, A)
    await within(panel()).findByText('登録済み')
    expect(stubEditor()).not.toHaveTextContent(/\b[12]\b/)
    expect(within(panel()).getByRole('button', { name: 'エディタへ読み込む' })).toBeInTheDocument()
    await user.selectOptions(meth(), B)
    await within(panel()).findByText('登録済み')
    expect(stubEditor()).not.toHaveTextContent(/\b[12]\b/)
    // 空のまま登録できない(別の対象の内容を上書きしない)
    expect(screen.getByRole('button', { name: '登録' })).toHaveAttribute('aria-disabled', 'true')
  })
})

describe('候補の取得の失敗', () => {
  it('同じクラスのまま、Enter で取り直せる', async () => {
    down = true
    const user = userEvent.setup()
    render(<App />)
    await user.type(cls(), SS)
    await user.tab()
    await screen.findByText(/BACKEND_UNAVAILABLE: down/)
    down = false
    await user.click(cls())
    await user.keyboard('{Enter}')
    expect(await screen.findByRole('option', { name: /^a\(\)/ })).toBeInTheDocument()
    await waitFor(() => expect(within(screen.getByRole('region', { name: '対象' })).queryByText(/BACKEND_UNAVAILABLE/)).toBeNull())
  })

  it('同じクラスのまま、blur で取り直せる', async () => {
    down = true
    const user = userEvent.setup()
    render(<App />)
    await user.type(cls(), SS)
    await user.tab()
    await screen.findByText(/BACKEND_UNAVAILABLE: down/)
    down = false
    await user.click(cls())
    await user.tab()
    expect(await screen.findByRole('option', { name: /^a\(\)/ })).toBeInTheDocument()
  })

  it('「再取得」ボタンで取り直せる', async () => {
    down = true
    const user = userEvent.setup()
    render(<App />)
    await user.type(cls(), SS)
    await user.tab()
    await screen.findByText(/BACKEND_UNAVAILABLE: down/)
    down = false
    await user.click(screen.getByRole('button', { name: '再取得' }))
    expect(await screen.findByRole('option', { name: /^a\(\)/ })).toBeInTheDocument()
    expect(screen.queryByRole('button', { name: '再取得' })).toBeNull()
  })

  it('履歴から同じ対象を選ぶと取り直す', async () => {
    localStorage.setItem('sidedoor.history', JSON.stringify([{ className: SS, method: A, beanName: '', script: '', at: 1 }]))
    down = true
    const user = userEvent.setup()
    render(<App />)
    await user.type(cls(), SS)
    await user.tab()
    await screen.findByText(/BACKEND_UNAVAILABLE: down/)
    down = false
    await user.click(within(screen.getByRole('region', { name: '履歴' })).getByRole('button', { name: /^a\(\)/ }))
    // 履歴の method は候補の取得前から選択肢に出るため、取得できた候補(b)で確かめる
    expect(await screen.findByRole('option', { name: /^b\(\)/ })).toBeInTheDocument()
  })

  it('Bean 全件の取得に失敗しても、次の機会に取り直す', async () => {
    down = true
    const user = userEvent.setup()
    render(<App />)
    await settle()
    expect(document.querySelector('#class-candidates option')).toBeNull()
    down = false
    await user.type(cls(), SS)
    await user.tab()
    await waitFor(() => expect(document.querySelector('#class-candidates option[value="app.Svc"]')).not.toBeNull())
  })
})

describe('クラス欄が未確定のとき', () => {
  it('Ctrl+Enter で、前のクラスのメソッドを実行しない', async () => {
    const user = userEvent.setup()
    render(<App />)
    await open(user, A)
    await user.clear(cls())
    await user.type(cls(), 'app.Other')
    await user.keyboard('{Control>}{Enter}{/Control}')
    await settle()
    expect(bodies).toHaveLength(0)
  })

  it('実行・登録・解除・保存を受け付けない', async () => {
    const user = userEvent.setup()
    render(<App />)
    await open(user, A)
    await typeStub(user, '1')
    await user.type(cls(), 'x')
    for (const name of ['登録', '解除', '保存']) {
      expect(screen.getByRole('button', { name })).toHaveAttribute('aria-disabled', 'true')
    }
    await user.click(screen.getByRole('button', { name: '登録' }))
    await user.click(screen.getByRole('tab', { name: '呼出し' }))
    expect(screen.getByRole('button', { name: '実行' })).toHaveAttribute('aria-disabled', 'true')
    await user.click(screen.getByRole('button', { name: '実行' }))
    await settle()
    expect(calls.filter((c) => c.startsWith('PUT') || c.startsWith('POST'))).toEqual([])
  })
})

describe('操作の受付', () => {
  it('全解除の確認中に別の操作が進行していれば、確認のボタンを無効にする', async () => {
    stubs = [{ className: SS, method: A, script: '1' }]
    const user = userEvent.setup()
    render(<App />)
    await user.click(await within(list()).findByRole('button', { name: /^a\(\)/ }))
    await user.click(within(list()).getByRole('button', { name: '全解除' }))
    const g = deferred()
    gate['PUT /stub a()'] = g.p
    await user.click(screen.getByRole('button', { name: '登録' }))
    const confirm = within(list()).getByRole('button', { name: 'すべて解除する' })
    expect(confirm).toHaveAttribute('aria-disabled', 'true')
    await user.click(confirm)
    expect(calls).not.toContain('DELETE /stubs')
    g.release()
    await settle()
    expect(confirm).toHaveAttribute('aria-disabled', 'false')
    await user.click(confirm)
    await waitFor(() => expect(calls).toContain('DELETE /stubs'))
  })

  it('実行中もフォーカスが実行ボタンに残り、二重には送らない', async () => {
    const user = userEvent.setup()
    render(<App />)
    await open(user, A)
    const g = deferred()
    gate['POST /invocations'] = g.p
    const run = screen.getByRole('button', { name: '実行' })
    await user.click(run)
    expect(run).toHaveFocus()
    expect(run).toHaveAttribute('aria-disabled', 'true')
    await user.click(run)
    await user.keyboard('{Control>}{Enter}{/Control}')
    g.release()
    await settle()
    expect(calls.filter((c) => c === 'POST /invocations')).toHaveLength(1)
  })

  it('エディタ内の Ctrl+Enter で、最新の内容を実行する', async () => {
    const user = userEvent.setup()
    render(<App />)
    await open(user, A)
    const view = EditorView.findFromDOM(screen.getByRole('textbox', { name: '引数のスクリプト' }))!
    view.dispatch({ changes: { from: 0, insert: '[1,2]' } })
    view.contentDOM.dispatchEvent(new KeyboardEvent('keydown', { key: 'Enter', code: 'Enter', keyCode: 13, ctrlKey: true, bubbles: true, cancelable: true }))
    await waitFor(() => expect(bodies).toHaveLength(1))
    expect(bodies[0]).toMatchObject({ className: SS, method: A, script: '[1,2]' })
  })

  it('エディタの外(メソッド欄)の Ctrl+Enter でも実行する', async () => {
    const user = userEvent.setup()
    render(<App />)
    await open(user, A)
    meth().focus()
    await user.keyboard('{Control>}{Enter}{/Control}')
    await waitFor(() => expect(bodies).toHaveLength(1))
  })

  it('スタブのタブでは Ctrl+Enter で何もしない', async () => {
    const user = userEvent.setup()
    render(<App />)
    await open(user, A)
    await typeStub(user, '1')
    await user.keyboard('{Control>}{Enter}{/Control}')
    await settle()
    expect(calls.filter((c) => c === 'POST /invocations' || c === 'PUT /stub')).toEqual([])
  })
})

describe('クラス欄の自動の確認と応答の順序', () => {
  beforeEach(() => {
    vi.useFakeTimers({ toFake: ['setTimeout', 'clearTimeout'] })
  })
  afterEach(() => vi.useRealTimers())

  const flush = () =>
    act(async () => {
      for (let i = 0; i < 3; i++) await new Promise((r) => setImmediate(r))
    })
  const tick = (ms: number) =>
    act(async () => {
      await vi.advanceTimersByTimeAsync(ms)
      for (let i = 0; i < 3; i++) await new Promise((r) => setImmediate(r))
    })
  // 打鍵と同じ inputType の input イベントを送る(inputType なしは、候補の選択として即座に確定する)。
  const typeClass = (v: string) => {
    const el = cls() as HTMLInputElement
    Object.getOwnPropertyDescriptor(HTMLInputElement.prototype, 'value')!.set!.call(el, v)
    fireEvent(el, new InputEvent('input', { bubbles: true, inputType: 'insertText' }))
  }
  const has = (re: RegExp) => screen.queryByRole('option', { name: re }) !== null

  async function start() {
    render(<App />)
    await flush()
  }

  it('確認の古い応答は、その後の入力を上書きしない(中断が間に合わなくても)', async () => {
    ignoreAbort = true
    await start()
    const g = deferred()
    gate['GET /methods'] = g.p
    typeClass(SS)
    await tick(400)
    typeClass('')
    g.release()
    await flush()
    expect(has(/^a\(\)/)).toBe(false)
    expect(screen.getByText('クラスとメソッドを選ぶと実行できます。')).toBeInTheDocument()
  })

  it('確認の古い応答は、その後の Enter の確定を上書きしない', async () => {
    ignoreAbort = true
    await start()
    const g = deferred()
    gate['GET /methods'] = g.p
    typeClass(SS)
    await tick(400)
    typeClass('app.Other')
    fireEvent.keyDown(cls(), { key: 'Enter' })
    await flush()
    g.release()
    await flush()
    expect(has(/^c\(\)/)).toBe(true)
    expect(has(/^a\(\)/)).toBe(false)
  })

  it('確認の古い応答は、その後のスタブ一覧からの選択を上書きしない', async () => {
    ignoreAbort = true
    stubs = [{ className: 'app.Other', method: 'c()', script: '1' }]
    await start()
    const g = deferred()
    gate['GET /methods'] = g.p
    typeClass(SS)
    await tick(400)
    fireEvent.click(within(list()).getByRole('button', { name: /^c\(\)/ }))
    await flush()
    g.release()
    await flush()
    expect(has(/^c\(\)/)).toBe(true)
    expect(has(/^a\(\)/)).toBe(false)
    expect(meth()).toHaveValue('c()')
  })

  it('確認中も、確定済みのクラスの候補の取得は続く。確認が成功すると、古い取得は新しい候補を上書きしない', async () => {
    ignoreAbort = true
    await start()
    const g1 = deferred()
    gate['GET /methods'] = g1.p
    typeClass(SS)
    fireEvent.blur(cls()) // 確定済みのクラスの取得(g1 で待たせる)
    await flush()
    const g2 = deferred()
    gate['GET /methods'] = g2.p
    typeClass('app.Other')
    await tick(400) // 確認(g2 で待たせる)
    expect(screen.getByText('候補を取得中…')).toBeInTheDocument()
    g2.release()
    await flush()
    expect(has(/^c\(\)/)).toBe(true)
    g1.release() // 古い取得の応答が、後から届く
    await flush()
    expect(has(/^c\(\)/)).toBe(true)
    expect(has(/^a\(\)/)).toBe(false)
  })

  it('確認中に、確定済みのクラスの取得が先に終われば、その候補が出る', async () => {
    await start()
    const g1 = deferred()
    gate['GET /methods'] = g1.p
    typeClass(SS)
    fireEvent.blur(cls())
    await flush()
    const g2 = deferred()
    gate['GET /methods'] = g2.p
    typeClass('app.Other')
    await tick(400)
    g1.release()
    await flush()
    expect(has(/^a\(\)/)).toBe(true)
    g2.release()
    await flush()
    expect(has(/^c\(\)/)).toBe(true)
  })
})
