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

// スタブ一覧の自動更新。時間は setTimeout だけを偽物にして進める(応答の処理は実時間のまま)。
const SS = 'app.Svc'
const A = 'a()'
const B = 'b()'
const json = (status: number, body: unknown) =>
  new Response(JSON.stringify(body), { status, headers: { 'Content-Type': 'application/json' } })
type Stub = { className: string; method: string; script: string; runs?: number }

let stubs: Stub[]
let calls: string[]
let gate: Record<string, Promise<void> | undefined>
let listStatus: number
let deleteFails: boolean
let putFails: boolean
const deferred = () => {
  let release!: () => void
  const p = new Promise<void>((r) => (release = r))
  return { p, release }
}
const count = (key: string) => calls.filter((c) => c === key).length
const flush = () =>
  act(async () => {
    for (let i = 0; i < 3; i++) await new Promise((r) => setImmediate(r))
  })
const tick = (ms: number) =>
  act(async () => {
    await vi.advanceTimersByTimeAsync(ms)
    for (let i = 0; i < 3; i++) await new Promise((r) => setImmediate(r))
  })
const setVisibility = (state: 'visible' | 'hidden') => {
  Object.defineProperty(document, 'visibilityState', { configurable: true, get: () => state })
  document.dispatchEvent(new Event('visibilitychange'))
}
const focusWindow = () => window.dispatchEvent(new Event('focus'))

beforeEach(() => {
  stubs = []
  calls = []
  gate = {}
  listStatus = 200
  deleteFails = false
  putFails = false
  vi.useFakeTimers({ toFake: ['setTimeout', 'clearTimeout'] })
  vi.stubGlobal('fetch', vi.fn(async (url: string, init?: RequestInit) => {
    const u = new URL(url, 'http://x')
    const key = `${init?.method ?? 'GET'} ${u.pathname.replace('/sidedoor/v1', '')}`
    calls.push(key)
    const cn = u.searchParams.get('className')
    const m = u.searchParams.get('method')
    const compute = () => {
      switch (key) {
        case 'GET /beans': return json(200, { beans: [{ beanName: 'svc', className: SS }] })
        case 'GET /methods': return json(200, { methods: [A, B].map((x) => ({ method: x, shortMethod: x, returnType: 'int', declaringClass: cn })) })
        case 'GET /stubs':
          if (listStatus === 401) return json(401, { code: 'UNAUTHORIZED', message: 'no' })
          if (listStatus !== 200) return json(listStatus, { code: 'BACKEND_UNAVAILABLE', message: 'down' })
          return json(200, { stubs: [...stubs] })
        case 'GET /stub': { const s = stubs.find((x) => x.className === cn && x.method === m); return s ? json(200, s) : json(404, { code: 'STUB_NOT_FOUND', message: 'none' }) }
        case 'PUT /stub': {
          // 失敗と返るときも、登録はされている(応答だけが失われた)。
          const s = { className: cn!, method: m!, script: JSON.parse(init!.body as string).script as string, runs: 0 }
          stubs = [...stubs.filter((x) => !(x.className === cn && x.method === m)), s]
          return putFails ? json(502, { code: 'BACKEND_UNAVAILABLE', message: 'down' }) : json(200, s)
        }
        case 'DELETE /stub': if (deleteFails) return json(502, { code: 'BACKEND_UNAVAILABLE', message: 'down' }); { const n = stubs.length; stubs = stubs.filter((x) => !(x.className === cn && x.method === m)); return json(200, { removed: n - stubs.length }) }
      }
      return json(404, { code: 'X', message: key })
    }
    const res = compute() // サーバは要求の時点で処理し、応答だけを gate で遅らせる
    const gk = `${key} ${m ?? ''}`.trim()
    const g = gate[gk]
    delete gate[gk]
    if (g) await g
    if (init?.signal?.aborted) throw new DOMException('aborted', 'AbortError')
    return res
  }))
})
afterEach(() => {
  vi.useRealTimers()
  vi.unstubAllGlobals()
  delete (document as { visibilityState?: unknown }).visibilityState
})

const list = () => screen.getByRole('region', { name: 'スタブ一覧' })
const panel = () => document.getElementById('op-panel-stub')!
const stubEditor = () => screen.getByRole('textbox', { name: '戻り値のスクリプト' })
const open = async () => {
  render(<App />)
  await flush()
}
/** 一覧から選んで、対象とエディタに反映する。 */
const pick = async (name: RegExp) => {
  fireEvent.click(within(list()).getByRole('button', { name }))
  await flush()
}

describe('スタブ一覧の自動更新', () => {
  it('5秒ごとに、CLI などで登録したスタブが現れ、解除したスタブが消える', async () => {
    await open()
    expect(within(list()).getByText('登録済みのスタブはありません。')).toBeInTheDocument()
    stubs = [{ className: SS, method: A, script: '1' }]
    await tick(4999)
    expect(within(list()).queryByText(/^a\(\)/)).not.toBeInTheDocument()
    await tick(1)
    expect(within(list()).getByText('a()')).toBeInTheDocument()
    stubs = []
    await tick(5000)
    expect(within(list()).queryByText('a()')).not.toBeInTheDocument()
    expect(within(list()).getByText('登録済みのスタブはありません。')).toBeInTheDocument()
  })

  it('動いた回数を示し、自動で更新する。回数だけの変化では、登録状況を取り直さない', async () => {
    stubs = [{ className: SS, method: A, script: '1', runs: 0 }, { className: SS, method: B, script: '2' }]
    await open()
    await pick(/^a\(\)/)
    const rows = () => within(list()).getAllByRole('listitem').map((r) => r.textContent)
    expect(rows()[0]).toContain('まだ動いていません')
    expect(rows()[1]).not.toMatch(/動/) // 回数を返さない、古い対象アプリ
    const n = count('GET /stub')
    stubs = [{ ...stubs[0]!, runs: 3 }, stubs[1]!]
    await tick(5000)
    expect(rows()[0]).toContain('3回動きました')
    expect(count('GET /stub')).toBe(n)
    stubs = [{ ...stubs[0]!, script: '9', runs: 0 }, stubs[1]!]
    await tick(5000)
    expect(rows()[0]).toContain('まだ動いていません')
    expect(count('GET /stub')).toBe(n + 1)
  })

  it('開いた直後の最初の取得と二重に要求しない', async () => {
    await open()
    expect(count('GET /stubs')).toBe(1)
    await tick(4999)
    expect(count('GET /stubs')).toBe(1)
    await tick(1)
    expect(count('GET /stubs')).toBe(2)
  })

  it('前の応答が終わってから5秒を数え、要求をためない', async () => {
    await open()
    const g = deferred()
    gate['GET /stubs'] = g.p
    await tick(5000)
    expect(count('GET /stubs')).toBe(2)
    await tick(20000)
    expect(count('GET /stubs')).toBe(2)
    g.release()
    await flush()
    await tick(4999)
    expect(count('GET /stubs')).toBe(2)
    await tick(1)
    expect(count('GET /stubs')).toBe(3)
  })

  it('隠れている間は要求しない。見えるようになったらすぐ取り直し、そこから5秒を数え直す', async () => {
    await open()
    await act(async () => setVisibility('hidden'))
    await tick(30000)
    expect(count('GET /stubs')).toBe(1)
    stubs = [{ className: SS, method: A, script: '1' }]
    await act(async () => setVisibility('visible'))
    await flush()
    expect(count('GET /stubs')).toBe(2)
    expect(within(list()).getByText('a()')).toBeInTheDocument()
    await tick(4999)
    expect(count('GET /stubs')).toBe(2)
    await tick(1)
    expect(count('GET /stubs')).toBe(3)
  })

  it('ウィンドウがフォーカスを得たらすぐ取り直し、そこから5秒を数え直す', async () => {
    await open()
    await tick(3000)
    await act(async () => focusWindow())
    await flush()
    expect(count('GET /stubs')).toBe(2)
    await tick(4999)
    expect(count('GET /stubs')).toBe(2)
    await tick(1)
    expect(count('GET /stubs')).toBe(3)
  })

  it('見えるようになるのとフォーカスが同時でも、要求は1回', async () => {
    await open()
    await act(async () => setVisibility('hidden'))
    await act(async () => {
      setVisibility('visible')
      focusWindow()
    })
    await flush()
    expect(count('GET /stubs')).toBe(2)
  })

  it('隠れている間のフォーカスでは取り直さない', async () => {
    await open()
    await act(async () => setVisibility('hidden'))
    await act(async () => focusWindow())
    await flush()
    expect(count('GET /stubs')).toBe(1)
  })

  it('アンマウントしたあとは要求しない', async () => {
    const { unmount } = render(<App />)
    await flush()
    unmount()
    const n = calls.length
    await tick(20000)
    act(() => focusWindow())
    await flush()
    expect(calls).toHaveLength(n)
  })

  it('中身が同じなら、一覧も選択中の対象の登録状況も取り直さない', async () => {
    stubs = [{ className: SS, method: A, script: '1' }]
    await open()
    await pick(/^a\(\)/)
    const n = count('GET /stub')
    await tick(5000)
    expect(count('GET /stubs')).toBe(2)
    expect(count('GET /stub')).toBe(n)
  })

  it('401 では自動の取得を止める(フォーカスでも取り直さない)。手動の再読込みが成功すれば再開する', async () => {
    await open()
    listStatus = 401
    await tick(5000)
    expect(within(list()).getByText('認証が必要です(401)')).toBeInTheDocument()
    expect(count('GET /stubs')).toBe(2)
    await tick(30000)
    act(() => focusWindow())
    await flush()
    expect(count('GET /stubs')).toBe(2)

    // 手動の取得が失敗する間は止まったまま
    fireEvent.click(within(list()).getByRole('button', { name: '再読込み' }))
    await flush()
    expect(count('GET /stubs')).toBe(3)
    await tick(30000)
    expect(count('GET /stubs')).toBe(3)

    listStatus = 200
    fireEvent.click(within(list()).getByRole('button', { name: '再読込み' }))
    await flush()
    expect(within(list()).queryByText('認証が必要です(401)')).not.toBeInTheDocument()
    expect(count('GET /stubs')).toBe(4)
    await tick(5000)
    expect(count('GET /stubs')).toBe(5)
  })

  it('502 では、前の一覧を残したまま間隔どおり続け、直れば失敗の表示が消える', async () => {
    stubs = [{ className: SS, method: A, script: '1' }]
    await open()
    expect(within(list()).getByText('a()')).toBeInTheDocument()
    listStatus = 502
    await tick(5000)
    expect(within(list()).getByText('BACKEND_UNAVAILABLE', { exact: false })).toBeInTheDocument()
    expect(within(list()).getByText('a()')).toBeInTheDocument()
    expect(within(list()).queryByText('読込み中…')).not.toBeInTheDocument()
    await tick(5000)
    expect(count('GET /stubs')).toBe(3)
    listStatus = 200
    await tick(5000)
    expect(count('GET /stubs')).toBe(4)
    expect(within(list()).queryByText('BACKEND_UNAVAILABLE', { exact: false })).not.toBeInTheDocument()
  })

  it('操作の前に出した自動の取得が、操作の最中に届いても捨てる。操作が終われば最新の一覧になる', async () => {
    stubs = [{ className: SS, method: A, script: '1' }]
    await open()
    stubs = [{ className: SS, method: A, script: '1' }, { className: SS, method: B, script: '2' }] // CLI で増えた
    const g = deferred()
    gate['GET /stubs'] = g.p
    await tick(5000) // この応答([a(), b()])は、解除の最中に届く
    expect(count('GET /stubs')).toBe(2)
    const d = deferred()
    gate['DELETE /stub a()'] = d.p
    fireEvent.click(within(list()).getByRole('button', { name: /^解除: .*#a\(\)/ }))
    await flush()
    g.release()
    await flush()
    expect(within(list()).queryByText('b()')).not.toBeInTheDocument() // 古い応答は反映しない
    d.release()
    await flush()
    expect(within(list()).queryByText('a()')).not.toBeInTheDocument()
    expect(within(list()).getByText('b()')).toBeInTheDocument()
    expect(screen.getByText('a() を解除しました。')).toBeInTheDocument()
  })

  it('操作の最中は、自動の取得を飛ばす', async () => {
    stubs = [{ className: SS, method: A, script: '1' }]
    await open()
    const g = deferred()
    gate['DELETE /stub a()'] = g.p
    fireEvent.click(within(list()).getByRole('button', { name: /^解除:/ }))
    await flush()
    const n = count('GET /stubs')
    await tick(20000)
    expect(count('GET /stubs')).toBe(n)
    g.release()
    await flush()
  })
})

describe('スタブ一覧の自動更新: 選択中の対象の登録状況', () => {
  const statuses = () => within(panel()).getAllByRole('status').map((x) => x.textContent).join(' | ')
  const register = async () => {
    fireEvent.click(within(panel()).getByRole('button', { name: '登録' }))
    await flush()
  }
  /** エディタの内容を、入力したものとして替える。 */
  const type = async (text: string) => {
    const view = EditorView.findFromDOM(stubEditor())!
    await act(async () => view.dispatch({ changes: { from: 0, to: view.state.doc.length, insert: text } }))
  }
  const unregister = async () => {
    fireEvent.click(within(panel()).getByRole('button', { name: '解除' }))
    await flush()
  }

  it('一覧が変わったら登録状況を取り直す。「確認中…」に戻さず、前と違えば残る文言を消し、エディタは変えない', async () => {
    stubs = [{ className: SS, method: A, script: '1' }]
    await open()
    await pick(/^a\(\)/)
    await unregister()
    expect(statuses()).toMatch(/解除しました。/)
    expect(statuses()).toMatch(/登録されていません/)
    const editor = stubEditor().textContent
    expect(editor).toBe('1')

    stubs = [{ className: SS, method: A, script: '2' }] // CLI で登録された
    const g = deferred()
    gate['GET /stub a()'] = g.p
    const n = count('GET /stub')
    await tick(5000)
    expect(count('GET /stub')).toBe(n + 1)
    expect(statuses()).not.toMatch(/確認中/)
    expect(statuses()).toMatch(/解除しました。/) // 応答が来るまでは前のまま
    g.release()
    await flush()
    expect(statuses()).toMatch(/登録済み/)
    expect(statuses()).not.toMatch(/解除しました。/)
    expect(stubEditor().textContent).toBe(editor)
  })

  it('登録状況が前と同じなら、残る文言は消さない', async () => {
    stubs = [{ className: SS, method: A, script: '1' }]
    await open()
    await pick(/^a\(\)/)
    await unregister()
    stubs = [{ className: SS, method: B, script: '9' }] // 別のスタブが増えただけ(a() は解除のまま)
    const n = count('GET /stub')
    await tick(5000)
    expect(count('GET /stub')).toBe(n + 1)
    expect(statuses()).toMatch(/解除しました。/)
    expect(statuses()).toMatch(/登録されていません/)
  })

  it('動いた回数だけが変わっていたときも、残る文言は消さない', async () => {
    stubs = [{ className: SS, method: A, script: '1', runs: 0 }]
    await open()
    await pick(/^a\(\)/)
    await register()
    expect(statuses()).toMatch(/登録しました。/)
    // 呼ばれて回数が増え、別のスタブも登録された。
    stubs = [{ ...stubs[0]!, runs: 5 }, { className: SS, method: B, script: '9', runs: 0 }]
    const n = count('GET /stub')
    await tick(5000)
    expect(count('GET /stub')).toBe(n + 1)
    expect(statuses()).toMatch(/登録しました。/)
  })

  describe('ほかで登録内容が変わったとき', () => {
    const NOTICE = 'ほかで登録内容が変わりました。このまま登録すると上書きします。'
    const notice = () => within(panel()).queryByText(NOTICE)
    const elsewhere = (script: string) => { stubs = [{ className: SS, method: A, script, runs: 0 }] }
    const start = async () => {
      elsewhere('1')
      await open()
      await pick(/^a\(\)/)
    }

    it('自分で書き換えただけでは出さず、ほかで変わったら注意の色で示す。自分で登録すると消える', async () => {
      await start()
      await type('mine')
      await tick(5000)
      expect(statuses()).toMatch(/エディタの内容と異なります/)
      expect(notice()).toBeNull()
      elsewhere('2')
      await tick(5000)
      expect(notice()).toHaveClass('notice', 'warn')
      expect(stubEditor().textContent).toBe('mine')
      await tick(5000) // 取り直しても残る
      expect(notice()).toBeInTheDocument()
      await register()
      expect(notice()).toBeNull()
      expect(statuses()).toMatch(/登録しました。/)
      // その後に自分で書き換えても、出さない。
      await type('mine2')
      await tick(5000)
      expect(notice()).toBeNull()
    })

    it('エディタへ読み込むと、確かめたことになる', async () => {
      await start()
      await type('mine')
      elsewhere('2')
      await tick(5000)
      expect(notice()).toBeInTheDocument()
      fireEvent.click(within(panel()).getByRole('button', { name: 'エディタへ読み込む' }))
      await flush()
      expect(stubEditor().textContent).toBe('2')
      await type('2 + 1')
      expect(statuses()).toMatch(/エディタの内容と異なります/)
      expect(notice()).toBeNull()
    })

    it('元の内容に戻れば消える。未登録だった対象に登録されたときも出し、解除されれば消える', async () => {
      await start()
      await type('mine')
      elsewhere('2')
      await tick(5000)
      elsewhere('1')
      await tick(5000)
      expect(notice()).toBeNull()
      await unregister()
      elsewhere('3')
      await tick(5000)
      expect(notice()).toBeInTheDocument()
      stubs = []
      await tick(5000)
      expect(notice()).toBeNull()
      expect(statuses()).toMatch(/登録されていません/)
    })

    it('「再読込み」で見つかったときも出す。エディタが空なら、登録できないので出さない', async () => {
      await start()
      await type('mine')
      elsewhere('2')
      fireEvent.click(within(list()).getByRole('button', { name: '再読込み' }))
      await flush()
      expect(notice()).toBeInTheDocument()
      await type('')
      expect(notice()).toBeNull()
    })

    it('失敗と返った自分の登録を、ほかでの変更と取り違えない', async () => {
      await start()
      await type('mine')
      putFails = true
      await register()
      await type('mine2')
      expect(statuses()).toMatch(/エディタの内容と異なります/)
      expect(notice()).toBeNull()
    })

    it('対象を選び直したら、そのときの内容を確かめたものとする', async () => {
      elsewhere('1')
      stubs.push({ className: SS, method: B, script: 'b' })
      await open()
      await pick(/^a\(\)/)
      stubs = [{ className: SS, method: A, script: '2' }, stubs[1]!]
      await tick(5000)
      expect(notice()).toBeInTheDocument()
      await pick(/^b\(\)/)
      expect(notice()).toBeNull()
      await pick(/^a\(\)/)
      expect(notice()).toBeNull()
    })
  })

  it('取り直しの間に対象が替わったら、古い応答で上書きしない', async () => {
    stubs = [{ className: SS, method: A, script: '1' }, { className: SS, method: B, script: 'b' }]
    await open()
    await pick(/^a\(\)/)
    stubs = [{ className: SS, method: A, script: '2' }, { className: SS, method: B, script: 'b' }]
    const g = deferred()
    gate['GET /stub a()'] = g.p
    await tick(5000)
    await pick(/^b\(\)/) // 取り直しの間に対象を替える
    await flush()
    expect(statuses()).toMatch(/登録済み/)
    g.release()
    await flush()
    expect(stubEditor().textContent).toBe('b')
    expect(statuses()).toMatch(/登録済み/)
    expect(statuses()).toMatch(/エディタの内容と同じです/)
  })

  it('取り直しの間に操作が始まったら、古い応答で操作の結果を上書きしない', async () => {
    stubs = [{ className: SS, method: A, script: '1' }]
    await open()
    await pick(/^a\(\)/)
    stubs = [{ className: SS, method: A, script: '2' }]
    const g = deferred()
    gate['GET /stub a()'] = g.p
    await tick(5000)
    await unregister() // 古い応答は「登録済み(2)」
    expect(statuses()).toMatch(/解除しました。/)
    g.release()
    await flush()
    expect(statuses()).toMatch(/解除しました。/)
    expect(statuses()).toMatch(/登録されていません/)
    expect(statuses()).not.toMatch(/登録済み/)
  })

  it('取り直しの間に、別の対象の解除が始まったときも、古い応答は捨てる', async () => {
    stubs = [{ className: SS, method: A, script: '1' }, { className: SS, method: B, script: 'b' }]
    await open()
    await pick(/^a\(\)/)
    stubs = [{ className: SS, method: A, script: '2' }, { className: SS, method: B, script: 'b' }]
    const g = deferred()
    gate['GET /stub a()'] = g.p
    await tick(5000)
    const d = deferred()
    gate['DELETE /stub b()'] = d.p
    fireEvent.click(within(list()).getByRole('button', { name: /^解除: .*#b\(\)/ }))
    await flush()
    g.release()
    await flush()
    expect(statuses()).toMatch(/エディタの内容と同じです/) // 「異なります」(応答の2)にはしない
    d.release()
    await flush()
    expect(statuses()).toMatch(/エディタの内容と異なります/) // 捨てた分は、操作が終わってから取り直す
  })

  it('操作のあとの取得で外からの変更が見つかったときも、選択中の対象の登録状況を合わせる', async () => {
    stubs = [{ className: SS, method: A, script: '1' }, { className: SS, method: B, script: 'b' }]
    await open()
    await pick(/^a\(\)/)
    expect(statuses()).toMatch(/エディタの内容と同じです/)
    stubs = [{ className: SS, method: A, script: '2' }, { className: SS, method: B, script: 'b' }] // CLI で変わった
    fireEvent.click(within(list()).getByRole('button', { name: /^解除: .*#b\(\)/ })) // 次の自動の取得より先に操作する
    await flush()
    expect(count('GET /stubs')).toBe(2)
    expect(statuses()).toMatch(/エディタの内容と異なります/)
  })

  it('取り直しを捨てた操作が失敗しても、操作が終わってから取り直す', async () => {
    stubs = [{ className: SS, method: A, script: '1' }, { className: SS, method: B, script: 'b' }]
    await open()
    await pick(/^a\(\)/)
    stubs = [{ className: SS, method: A, script: '2' }, { className: SS, method: B, script: 'b' }]
    gate['GET /stub a()'] = deferred().p // 応答が来ないまま、操作で捨てられる
    await tick(5000)
    deleteFails = true // 失敗した操作のあとは、一覧を取り直さない
    fireEvent.click(within(list()).getByRole('button', { name: /^解除: .*#b\(\)/ }))
    await flush()
    expect(statuses()).toMatch(/エディタの内容と異なります/)
  })

  it('登録状況の確認の途中で操作しても、そのあとの外からの変更を取り込む', async () => {
    stubs = [{ className: SS, method: A, script: '1' }]
    await open()
    gate['GET /stub a()'] = deferred().p // 応答が来ないまま、操作で中断される
    await pick(/^a\(\)/)
    await unregister()
    expect(statuses()).toMatch(/登録されていません/)
    stubs = [{ className: SS, method: A, script: '2' }]
    await tick(5000)
    expect(statuses()).toMatch(/登録済み/)
  })
})
