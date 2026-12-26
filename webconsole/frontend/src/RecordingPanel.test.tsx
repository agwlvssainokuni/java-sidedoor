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
import { reveal } from './reveal'
import { ROLLBACK_INSIDE_SCRIPT } from './recording'
import type { RecordSummary } from './types'

// スクロールの量は reveal.test.ts で確かめる。ここでは、呼ばれるかどうかだけを見る。
vi.mock('./reveal', () => ({ reveal: vi.fn() }))

// 「記録」のタブ。対象アプリの API は模擬の応答で置き換える。
const SVC = 'a.b.CustomerService'
const REPO = 'a.b.CustomerRepository'
const REGISTER = 'register(java.lang.String)'
const FIND = 'findByName(java.lang.String)'
const ROLLBACK_HEAD = "const tx = Java.type('org.springframework.transaction.interceptor.TransactionAspectSupport').currentTransactionStatus()"

const json = (status: number, body: unknown) =>
  new Response(JSON.stringify(body), { status, headers: { 'Content-Type': 'application/json' } })

const summary = (id: number, request: string, status: number, callCount = 2) => ({
  id, startedAt: '2026-12-24T10:00:05.123+09:00', request, status, callCount,
})
const RECORDS = [
  summary(13, 'POST /api/customers/bob', 500),
  summary(12, 'POST /api/customers/bob', 201),
  summary(11, 'GET /api/customers', 200, 1),
]
// 同じリクエストの成功と失敗がない一覧(比べる記録を自動では選ばない)。
const NO_PAIR = [
  summary(13, 'POST /api/customers/bob', 500),
  summary(12, 'POST /api/customers/alice', 201),
  summary(11, 'GET /api/customers', 200, 1),
]
const detail13 = {
  ...RECORDS[0],
  calls: [
    { index: 0, depth: 0, className: SVC, method: REGISTER, arguments: ['"bob"'], outcome: 'THREW',
      exception: { type: 'a.b.DuplicateException', message: 'dup bob' }, transaction: `${SVC}.register` },
    { index: 1, depth: 1, className: REPO, method: FIND, arguments: ['"bob"'], outcome: 'RETURNED',
      result: 'Optional[Customer{id=1}]', transaction: `${SVC}.register`, stubbed: true, replaced: true },
  ],
}
const detail12 = {
  ...RECORDS[1],
  calls: [
    { index: 0, depth: 0, className: SVC, method: REGISTER, arguments: ['"bob"'], outcome: 'RETURNED', result: 'Customer{id=2}' },
    { index: 1, depth: 1, className: REPO, method: FIND, arguments: ['"bob"'], outcome: 'RETURNED', result: 'Optional.empty' },
  ],
}
const diffPresence = {
  kind: 'PRESENCE',
  base: { index: 1, className: REPO, method: FIND, arguments: ['"bob"'], outcome: 'RETURNED', result: 'Optional.empty' },
  target: { index: 1, className: REPO, method: FIND, arguments: ['"bob"'], outcome: 'RETURNED', result: 'Optional[Customer{id=1}]' },
}
const COMPARISON = {
  base: 12, target: 13, differences: [diffPresence], suggested: 0,
  rollbackPoints: [{ className: SVC, method: REGISTER }],
}

const SCRIPT_OK = { className: REPO, method: FIND, script: '// 記録 #12\nOptional.empty()', notes: [] as string[] }

interface Call { method: string; path: string; params: URLSearchParams; body?: any }
let calls: Call[]
let enabled: boolean
let records: RecordSummary[]
let details: Record<number, any>
let comparison: (base: string, target: string) => Response
let recordScript: (id: string, call: string) => Response
let stubList: unknown[]
let recordingStatus: (() => Response) | null
let recordsResponse: (() => Response) | null
let gate: Record<string, Promise<void> | undefined>
let ignoreAbort: boolean
const deferred = () => {
  let release!: () => void
  const p = new Promise<void>((r) => (release = r))
  return { p, release }
}
const settle = () => act(async () => { await new Promise((r) => setTimeout(r, 25)) })
const count = (method: string, path: string) => calls.filter((c) => c.method === method && c.path === path).length

beforeEach(() => {
  calls = []
  enabled = false
  records = [...RECORDS]
  details = { 13: detail13, 12: detail12 }
  comparison = () => json(200, COMPARISON)
  recordScript = () => json(200, SCRIPT_OK)
  stubList = []
  recordingStatus = null
  recordsResponse = null
  gate = {}
  vi.mocked(reveal).mockClear()
  ignoreAbort = false
  vi.stubGlobal('fetch', vi.fn(async (url: string, init?: RequestInit) => {
    const u = new URL(url, 'http://x')
    const call: Call = {
      method: init?.method ?? 'GET',
      path: u.pathname.replace('/sidedoor/v1', ''),
      params: u.searchParams,
      body: init?.body ? JSON.parse(init.body as string) : undefined,
    }
    calls.push(call)
    const key = `${call.method} ${call.path}`
    const compute = (): Response => {
      switch (key) {
        case 'GET /beans': return json(200, { beans: [{ beanName: 'svc', className: SVC }, { beanName: 'repo', className: REPO }] })
        case 'GET /methods': {
          const cn = u.searchParams.get('className')
          const m = cn === SVC ? REGISTER : FIND
          return json(200, { methods: [{ method: m, shortMethod: m.replace('java.lang.', ''), returnType: 'void', declaringClass: cn }] })
        }
        case 'GET /stubs': return json(200, { stubs: stubList })
        case 'GET /stub': return json(404, { code: 'STUB_NOT_FOUND', message: 'none' })
        case 'PUT /stub': return json(200, { className: 'x', method: 'y', script: call.body.script })
        case 'GET /recording': return recordingStatus ? recordingStatus() : json(200, { enabled })
        case 'PUT /recording': enabled = call.body.enabled; return json(200, { enabled })
        case 'GET /records': return recordsResponse ? recordsResponse() : json(200, { records })
        case 'DELETE /records': { const n = records.length; records = []; return json(200, { removed: n }) }
        case 'GET /record': {
          const d = details[Number(u.searchParams.get('id'))]
          return d ? json(200, d) : json(404, { code: 'RECORD_NOT_FOUND', message: 'none' })
        }
        case 'GET /record-script': return recordScript(u.searchParams.get('id')!, u.searchParams.get('call')!)
        case 'GET /comparison': return comparison(u.searchParams.get('base')!, u.searchParams.get('target')!)
      }
      return json(404, { code: 'X', message: key })
    }
    const res = compute()
    const gk = key === 'GET /record' ? `${key} ${u.searchParams.get('id')}` : key
    const g = gate[gk]
    delete gate[gk] // 一度だけ遅らせる
    if (g) await g
    if (init?.signal?.aborted && !ignoreAbort) throw new DOMException('aborted', 'AbortError')
    return res
  }))
})
afterEach(() => vi.unstubAllGlobals())

type User = ReturnType<typeof userEvent.setup>
const recPanel = () => document.getElementById('op-panel-record')!
const inRec = () => within(recPanel())
const stubEditorText = () =>
  EditorView.findFromDOM(screen.getByRole('textbox', { name: '戻り値のスクリプト' }))!.state.doc.toString()
const baseRadio = (id: number) => inRec().getByRole('radio', { name: new RegExp(`^基準にする: #${id} `) })
const targetRadio = (id: number) => inRec().getByRole('radio', { name: new RegExp(`^比較先にする: #${id} `) })
const compareButton = () => inRec().getByRole('button', { name: '比べる' })

async function openRecording(user: User) {
  await user.click(screen.getByRole('tab', { name: '記録' }))
  await settle()
}
async function compare(user: User) {
  await user.click(baseRadio(12))
  await user.click(targetRadio(13))
  await user.click(compareButton())
  await inRec().findByRole('region', { name: '比較の結果' })
}

describe('記録のタブ: 開始と停止', () => {
  it('タブを開くまでは記録の API を呼ばず、初めて開いたときに状態と一覧を取る', async () => {
    const user = userEvent.setup()
    render(<App />)
    await settle()
    expect(calls.filter((c) => /recording|record|comparison/.test(c.path))).toEqual([])
    await openRecording(user)
    expect(count('GET', '/recording')).toBe(1)
    expect(count('GET', '/records')).toBe(1)
    await user.click(screen.getByRole('tab', { name: 'スタブ' }))
    await user.click(screen.getByRole('tab', { name: '記録' }))
    await settle()
    expect(count('GET', '/recording')).toBe(1)
  })

  it('タブは「呼出し」「スタブ」「記録」の順に3つある', () => {
    render(<App />)
    expect(screen.getAllByRole('tab').map((t) => t.textContent)).toEqual(['呼出し', 'スタブ', '記録'])
  })

  it('止まっているときは「記録を始める」で開始し、状態が「記録中」になる', async () => {
    const user = userEvent.setup()
    render(<App />)
    await openRecording(user)
    expect(await inRec().findByText('記録していません')).toBeInTheDocument()
    await user.click(inRec().getByRole('button', { name: '記録を始める' }))
    expect(await inRec().findByText('記録中')).toBeInTheDocument()
    expect(calls.find((c) => c.method === 'PUT' && c.path === '/recording')?.body).toEqual({ enabled: true })
    expect(inRec().getByRole('button', { name: '記録を止める' })).toBeInTheDocument()
  })

  it('値を隠す名前を示し、隠さない設定ならそのことを示す。古い対象アプリでは何も示さない', async () => {
    const user = userEvent.setup()
    const show = async (masked?: string[]) => {
      recordingStatus = () => json(200, { enabled: false, ...(masked ? { masked } : {}) })
      const { unmount } = render(<App />)
      await openRecording(user)
      await inRec().findByText('記録していません')
      const text = inRec().getByText(/アスペクトの範囲のメソッドだけを記録します/).closest('section, [role=tabpanel]')?.textContent ?? ''
      unmount()
      return text
    }
    expect(await show(['password', 'token'])).toContain('名前に password、token を含むもの)は隠して、***(a1b2c3) のように示します')
    expect(await show([])).toContain('隠さずに残します')
    expect(await show()).not.toContain('隠')
  })

  it('記録中は「記録を止める」で停止し、一覧を取り直す', async () => {
    enabled = true
    const user = userEvent.setup()
    render(<App />)
    await openRecording(user)
    await inRec().findByText('記録中')
    await user.click(inRec().getByRole('button', { name: '記録を止める' }))
    expect(await inRec().findByText('記録していません')).toBeInTheDocument()
    expect(calls.find((c) => c.method === 'PUT')?.body).toEqual({ enabled: false })
    await waitFor(() => expect(count('GET', '/records')).toBe(2))
  })

  it('説明に、記録の範囲と、要約がメモリに残ることを示す', async () => {
    const user = userEvent.setup()
    render(<App />)
    await openRecording(user)
    expect(inRec().getByText(/アスペクトの範囲/)).toBeInTheDocument()
    expect(inRec().getByText(/メモリ/)).toBeInTheDocument()
  })

  it('開始の応答待ちに続けて押しても、送るのは1回だけ', async () => {
    const user = userEvent.setup()
    render(<App />)
    await openRecording(user)
    await inRec().findByText('記録していません')
    const g = deferred()
    gate['PUT /recording'] = g.p
    const button = inRec().getByRole('button', { name: '記録を始める' })
    await user.click(button)
    await user.click(button)
    g.release()
    await settle()
    expect(count('PUT', '/recording')).toBe(1)
  })

  it('開始に失敗したら、失敗の内容を示し、状態は変えない', async () => {
    const user = userEvent.setup()
    render(<App />)
    await openRecording(user)
    await inRec().findByText('記録していません')
    const orig = globalThis.fetch as any
    vi.stubGlobal('fetch', vi.fn(async (url: string, init?: RequestInit) =>
      init?.method === 'PUT' && String(url).includes('/recording')
        ? json(400, { code: 'BAD_REQUEST', message: 'enabled が要ります' })
        : orig(url, init)))
    await user.click(inRec().getByRole('button', { name: '記録を始める' }))
    expect(await inRec().findByText(/enabled が要ります/)).toBeInTheDocument()
    expect(inRec().getByText('記録していません')).toBeInTheDocument()
  })
})

describe('記録のタブ: 一覧と選択', () => {
  it('リクエスト・ステータス・呼出しの件数を、API が返した順(新しい順)に示す', async () => {
    const user = userEvent.setup()
    render(<App />)
    await openRecording(user)
    const items = await inRec().findAllByRole('listitem')
    expect(items).toHaveLength(3)
    expect(items[0]).toHaveTextContent('POST /api/customers/bob')
    expect(items[0]).toHaveTextContent('500')
    expect(items[0]).toHaveTextContent('2 件')
    expect(items[2]).toHaveTextContent('GET /api/customers')
    expect(items[2]).toHaveTextContent('1 件')
  })

  it('空のときは、記録を始めてリクエストを送るよう案内する', async () => {
    records = []
    const user = userEvent.setup()
    render(<App />)
    await openRecording(user)
    expect(await inRec().findByText(/記録した呼出しがありません/)).toBeInTheDocument()
    expect(inRec().getByText(/記録を始めて/)).toBeInTheDocument()
  })

  it('「再読込み」で一覧を取り直す', async () => {
    const user = userEvent.setup()
    render(<App />)
    await openRecording(user)
    await inRec().findAllByRole('listitem')
    records = [summary(14, 'DELETE /api/customers/bob', 204)]
    await user.click(inRec().getByRole('button', { name: '再読込み' }))
    expect(await inRec().findByText('DELETE /api/customers/bob')).toBeInTheDocument()
    expect(inRec().queryByText('GET /api/customers')).not.toBeInTheDocument()
  })

  it('「比べる」は、基準と比較先に違う2件を選んだときだけ押せる', async () => {
    records = NO_PAIR // 自動で選ばれない一覧にして、何も選んでいない状態から始める
    const user = userEvent.setup()
    render(<App />)
    await openRecording(user)
    await inRec().findAllByRole('listitem')
    expect(compareButton()).toHaveAttribute('aria-disabled', 'true')
    await user.click(baseRadio(12))
    expect(compareButton()).toHaveAttribute('aria-disabled', 'true')
    await user.click(targetRadio(12))
    expect(compareButton()).toHaveAttribute('aria-disabled', 'true')
    await user.click(targetRadio(13))
    expect(compareButton()).toHaveAttribute('aria-disabled', 'false')
    await user.click(compareButton())
    expect(await inRec().findByRole('region', { name: '比較の結果' })).toBeInTheDocument()
    const req = calls.find((c) => c.path === '/comparison')!
    expect(req.params.get('base')).toBe('12')
    expect(req.params.get('target')).toBe('13')
  })

  it('基準は成功した1回目、比較先は失敗した2回目と案内する', async () => {
    records = NO_PAIR // 提案がないときの案内
    const user = userEvent.setup()
    render(<App />)
    await openRecording(user)
    await inRec().findAllByRole('listitem')
    expect(inRec().getByText(/基準:.*成功した1回目/)).toBeInTheDocument()
    expect(inRec().getByText(/比較先:.*失敗した2回目/)).toBeInTheDocument()
  })

  it('選択はキーボードだけでできる(基準も比較先もラジオボタン)', async () => {
    records = NO_PAIR // 何も選ばれていない状態から始める
    const user = userEvent.setup()
    render(<App />)
    await openRecording(user)
    await inRec().findAllByRole('listitem')
    baseRadio(13).focus()
    await user.keyboard('[ArrowDown]')
    expect(baseRadio(12)).toBeChecked()
    expect(inRec().getAllByRole('radio', { checked: true })).toHaveLength(1)
  })

  it('「全消去」は画面内で確認してから消す。やめれば消さない', async () => {
    const user = userEvent.setup()
    render(<App />)
    await openRecording(user)
    await inRec().findAllByRole('listitem')
    await user.click(inRec().getByRole('button', { name: '全消去' }))
    const confirm = inRec().getByRole('group', { name: '全消去の確認' })
    expect(confirm).toHaveTextContent('3 件')
    await user.click(within(confirm).getByRole('button', { name: 'やめる' }))
    expect(count('DELETE', '/records')).toBe(0)
    expect(inRec().queryByRole('group', { name: '全消去の確認' })).not.toBeInTheDocument()
    await user.click(inRec().getByRole('button', { name: '全消去' }))
    await user.click(within(inRec().getByRole('group', { name: '全消去の確認' })).getByRole('button', { name: 'すべて消去する' }))
    expect(await inRec().findByText(/3 件の記録を消去しました/)).toBeInTheDocument()
    expect(count('DELETE', '/records')).toBe(1)
    expect(inRec().queryAllByRole('listitem')).toHaveLength(0)
  })
})

describe('記録のタブ: 比べる記録の自動の選択', () => {
  const NEWER = [summary(15, 'GET /api/new', 500), summary(14, 'GET /api/new', 200)]
  const reload = async (user: User) => {
    await user.click(inRec().getByRole('button', { name: '再読込み' }))
    await settle()
  }
  const checkedOf = (group: '基準にする' | '比較先にする') =>
    inRec().queryAllByRole('radio', { checked: true, name: new RegExp(`^${group}`) })
  const resuggestButton = () => inRec().queryByRole('button', { name: '自動で選び直す' })
  async function open(user: User) {
    render(<App />)
    await openRecording(user)
    await inRec().findAllByRole('listitem')
  }

  it('何も選ばずに「比べる」を押せて、同じリクエストの成功を基準、失敗を比較先として送る', async () => {
    const user = userEvent.setup()
    await open(user)
    expect(baseRadio(12)).toBeChecked()
    expect(targetRadio(13)).toBeChecked()
    expect(compareButton()).toHaveAttribute('aria-disabled', 'false')
    expect(calls.filter((c) => c.path === '/comparison')).toHaveLength(0) // 比べる操作は自動では行わない
    await user.click(compareButton())
    await inRec().findByRole('region', { name: '比較の結果' })
    const req = calls.find((c) => c.path === '/comparison')!
    expect([req.params.get('base'), req.params.get('target')]).toEqual(['12', '13'])
  })

  it('手で選んでいない間は、一覧の更新で新しい組ができれば選択も替わる', async () => {
    const user = userEvent.setup()
    await open(user)
    records = [...NEWER, ...RECORDS]
    await reload(user)
    await waitFor(() => expect(targetRadio(15)).toBeChecked())
    expect(baseRadio(14)).toBeChecked()
    expect(checkedOf('基準にする')).toHaveLength(1)
  })

  it('基準だけ手で選んだあとは、基準は動かず、比較先は同じリクエストの最も新しい失敗に替わる', async () => {
    const user = userEvent.setup()
    await open(user)
    await user.click(baseRadio(11)) // 同じリクエストの失敗がないので、比較先は未選択
    expect(checkedOf('比較先にする')).toHaveLength(0)
    await user.click(baseRadio(12))
    expect(targetRadio(13)).toBeChecked()
    const NEWER_BOB = [summary(16, 'POST /api/customers/bob', 500), summary(15, 'GET /api/new', 500)]
    records = [...NEWER_BOB, ...RECORDS]
    await reload(user)
    await waitFor(() => expect(targetRadio(16)).toBeChecked())
    expect(baseRadio(12)).toBeChecked()
    expect(checkedOf('比較先にする')).toHaveLength(1)
  })

  it('比較先だけ手で選んだあとは、比較先は動かず、基準はそれより古い同じリクエストの最も新しい成功に替わる', async () => {
    const user = userEvent.setup()
    await open(user)
    await user.click(targetRadio(11)) // 同じリクエストの古い成功がないので、基準は未選択
    expect(checkedOf('基準にする')).toHaveLength(0)
    expect(compareButton()).toHaveAttribute('aria-disabled', 'true')
    await user.click(targetRadio(13))
    expect(baseRadio(12)).toBeChecked()
    // #13 より新しい成功は基準にならない。#13 と #12 の間に成功が現れれば、基準はそちらに替わる
    records = [summary(15, 'POST /api/customers/bob', 201), RECORDS[0]!, summary(14, 'POST /api/customers/bob', 200), ...RECORDS.slice(1)]
    await reload(user)
    await waitFor(() => expect(baseRadio(14)).toBeChecked())
    expect(targetRadio(13)).toBeChecked()
  })

  it('別のリクエストの失敗を比較先に選ぶと、基準もそのリクエストの成功に合う。相手がなければ未選択で「比べる」を押せない', async () => {
    const list = [summary(15, 'GET /api/new', 500), summary(14, 'GET /api/new', 200), ...RECORDS]
    records = list
    const user = userEvent.setup()
    await open(user)
    expect(baseRadio(14)).toBeChecked()
    await user.click(targetRadio(13))
    expect(baseRadio(12)).toBeChecked()
    expect(compareButton()).toHaveAttribute('aria-disabled', 'false')
    await user.click(targetRadio(11))
    expect(checkedOf('基準にする')).toHaveLength(0)
    expect(compareButton()).toHaveAttribute('aria-disabled', 'true')
    await user.click(compareButton())
    expect(count('GET', '/comparison')).toBe(0)
  })

  it('両方を手で選べば、一覧が更新されても動かない', async () => {
    const user = userEvent.setup()
    await open(user)
    await user.click(baseRadio(11))
    await user.click(targetRadio(13))
    records = [...NEWER, ...RECORDS]
    await reload(user)
    await waitFor(() => expect(inRec().getAllByRole('listitem')).toHaveLength(5))
    expect(baseRadio(11)).toBeChecked()
    expect(targetRadio(13)).toBeChecked()
  })

  it('比べている間に提案が替わっても、比較は中断せず、結果が出る', async () => {
    const user = userEvent.setup()
    await open(user)
    const g = deferred()
    gate['GET /comparison'] = g.p
    await user.click(compareButton())
    expect(await inRec().findByText('比べています…')).toBeInTheDocument()
    records = [...NEWER, ...RECORDS]
    await reload(user)
    await waitFor(() => expect(targetRadio(15)).toBeChecked())
    expect(inRec().getByText('比べています…')).toBeInTheDocument()
    g.release()
    expect(await inRec().findByRole('region', { name: '比較の結果' })).toBeInTheDocument()
    expect(inRec().queryByText('比べています…')).not.toBeInTheDocument()
    await settle()
    expect(inRec().getByRole('region', { name: '比較の結果' })).toBeInTheDocument() // 提案が替わっても結果は消えない
  })

  it('「自動で選び直す」は、手で選んでいて、いまの選択と違う提案があるときだけ出る', async () => {
    const user = userEvent.setup()
    await open(user)
    expect(resuggestButton()).not.toBeInTheDocument() // 提案を使っている
    await user.click(baseRadio(11))
    expect(resuggestButton()).toBeInTheDocument()
    await user.click(baseRadio(12)) // 手で選んだ結果が提案と同じ
    expect(resuggestButton()).not.toBeInTheDocument()
  })

  it('提案がないときは、手で選んでも「自動で選び直す」は出ない', async () => {
    records = NO_PAIR
    const user = userEvent.setup()
    await open(user)
    await user.click(baseRadio(12))
    await user.click(targetRadio(13))
    expect(resuggestButton()).not.toBeInTheDocument()
  })

  it('「自動で選び直す」は「比べる」のすぐ右にあり、押すと提案に戻ってボタンが消え、フォーカスは「比べる」へ移る', async () => {
    const user = userEvent.setup()
    await open(user)
    await user.click(baseRadio(11))
    const b = resuggestButton()!
    expect(b).not.toHaveClass('primary')
    expect(compareButton().nextElementSibling).toBe(b)
    await user.click(b)
    expect(baseRadio(12)).toBeChecked()
    expect(targetRadio(13)).toBeChecked()
    expect(resuggestButton()).not.toBeInTheDocument()
    expect(compareButton()).toHaveFocus()
    // 提案に戻ったので、一覧の更新でまた替わる
    records = [...NEWER, ...RECORDS]
    await reload(user)
    await waitFor(() => expect(targetRadio(15)).toBeChecked())
  })

  it('「自動で選び直す」は、比較中の要求を捨てる', async () => {
    const user = userEvent.setup()
    await open(user)
    await user.click(baseRadio(11))
    await user.click(targetRadio(13)) // 基準を手で選ぶと比較先は未選択になるので、両方選ぶ
    const g = deferred()
    gate['GET /comparison'] = g.p
    await user.click(compareButton())
    expect(await inRec().findByText('比べています…')).toBeInTheDocument()
    await user.click(resuggestButton()!)
    expect(inRec().queryByText('比べています…')).not.toBeInTheDocument()
    g.release()
    await settle()
    expect(inRec().queryByRole('region', { name: '比較の結果' })).not.toBeInTheDocument()
  })

  it('全消去のあとは提案に戻る(同じ id の記録が現れても、手で選んだ選択は残らない)', async () => {
    const user = userEvent.setup()
    await open(user)
    await user.click(baseRadio(11))
    await user.click(inRec().getByRole('button', { name: '全消去' }))
    await user.click(inRec().getByRole('button', { name: 'すべて消去する' }))
    await inRec().findByText(/3 件の記録を消去しました/)
    records = [...RECORDS]
    await reload(user)
    await waitFor(() => expect(inRec().getAllByRole('listitem')).toHaveLength(3))
    expect(baseRadio(12)).toBeChecked()
    expect(targetRadio(13)).toBeChecked()
  })

  it('手で選んだ記録が一覧から消えたら、そちらは手で選んでいない扱いに戻る。両方消えたら提案に戻る', async () => {
    const user = userEvent.setup()
    await open(user)
    await user.click(baseRadio(11))
    await user.click(targetRadio(13))
    records = [RECORDS[0]!, RECORDS[1]!] // #11 が消えた
    await reload(user)
    await waitFor(() => expect(inRec().getAllByRole('listitem')).toHaveLength(2))
    expect(baseRadio(12)).toBeChecked() // 手で選んでいない基準は、一覧から求め直す
    expect(targetRadio(13)).toBeChecked()

    records = [RECORDS[0]!] // #12 も、手で選んだ #13 以外は何もない
    await reload(user)
    await waitFor(() => expect(inRec().getAllByRole('listitem')).toHaveLength(1))
    expect(checkedOf('基準にする')).toHaveLength(0)
    expect(targetRadio(13)).toBeChecked()
    expect(compareButton()).toHaveAttribute('aria-disabled', 'true')

    records = [summary(21, 'GET /api/other', 500), summary(20, 'GET /api/other', 200)] // #13 も消えた
    await reload(user)
    await waitFor(() => expect(targetRadio(21)).toBeChecked())
    expect(baseRadio(20)).toBeChecked()
    expect(resuggestButton()).not.toBeInTheDocument()
  })

  it('対象アプリが再起動して同じ番号の別の記録が現れても、前に手で選んだ選択は戻らない', async () => {
    const user = userEvent.setup()
    await open(user)
    await user.click(baseRadio(11))
    records = []
    await reload(user)
    await inRec().findByText(/記録した呼出しがありません/)
    records = [...RECORDS] // 番号が振り直され、#11〜#13 まで増えた
    await reload(user)
    await waitFor(() => expect(inRec().getAllByRole('listitem')).toHaveLength(3))
    expect(baseRadio(12)).toBeChecked()
    expect(targetRadio(13)).toBeChecked()
    expect(resuggestButton()).not.toBeInTheDocument()
  })

  it('案内と、「比べる」の横の文言が、提案を使っているかどうかで替わる', async () => {
    const user = userEvent.setup()
    await open(user)
    expect(inRec().getByText('同じリクエストの成功(基準)と失敗(比較先)を選んであります。ほかの記録も選べます。')).toBeInTheDocument()
    const note = inRec().getByText('基準 #12 と比較先 #13 を比べます。')
    expect(note).toHaveClass('muted')
    await user.click(baseRadio(11))
    await user.click(targetRadio(13))
    expect(inRec().getByText(/手で選んだ記録は、一覧が更新されても変わりません。/)).toBeInTheDocument()
    expect(inRec().queryByText(/選んであります|自動で選びます/)).not.toBeInTheDocument()
    expect(inRec().getByText('基準 #11 と比較先 #13 を比べます。')).toBeInTheDocument()
    await user.click(compareButton())
    await inRec().findByRole('region', { name: '比較の結果' })
  })

  it('比べられないときと、比べている間の文言は今までどおり', async () => {
    records = NO_PAIR
    const user = userEvent.setup()
    await open(user)
    expect(inRec().getByText('基準と比較先に、違う記録を1件ずつ選ぶと比べられます。')).toBeInTheDocument()
    expect(inRec().getByText(/同じリクエストの成功と失敗があれば、自動で選びます。/)).toBeInTheDocument()
    expect(inRec().queryByText(/を比べます。/)).not.toBeInTheDocument()
    await user.click(baseRadio(12))
    await user.click(targetRadio(13))
    const g = deferred()
    gate['GET /comparison'] = g.p
    await user.click(compareButton())
    expect(await inRec().findByText('比べています…')).toBeInTheDocument()
    expect(inRec().queryByText(/を比べます。/)).not.toBeInTheDocument()
    g.release()
    await inRec().findByRole('region', { name: '比較の結果' })
  })
})

describe('記録のタブ: 最初の呼出しとスタブの印', () => {
  const ORDER = 'a.b.OrderService'
  const PLACE = 'place(java.lang.String, java.lang.String, int)'
  const first = (a: string) => ({ className: ORDER, method: PLACE, arguments: [`"${a}"`, '"C001"', '1'] })
  // stubbed が true のときは、結果を差し替えている。proceed は、スタブは動いたが元の処理の結果をそのまま返した。
  const rec = (id: number, status: number, a?: string, stubbed = false, proceed = false): RecordSummary => ({
    ...summary(id, 'POST /api/orders', status),
    ...(a === undefined ? {} : { firstCall: first(a) }),
    ...(stubbed ? { stubbed: true, replaced: !proceed } : {}),
  })
  const label = (a: string) => `OrderService#place("${a}", "C001", 1)`
  const itemOf = (id: number) => inRec().getAllByRole('listitem').find((li) => li.textContent?.includes(`#${id}`) && within(li).queryByRole('radio', { name: new RegExp(`^基準にする: #${id} `) }))!
  async function open(user: User) {
    render(<App />)
    await openRecording(user)
    await inRec().findAllByRole('listitem')
  }
  const note = () => inRec().getByText(/を比べます。/)

  it('一覧の各行に、最初の呼出しをリクエストの右に等幅で示し、全体を title に入れる。スタブで差し替えたものにだけ印を付ける', async () => {
    records = [rec(3, 500, 'A-001', true), rec(2, 201, 'A-001')]
    const user = userEvent.setup()
    await open(user)
    const call = await inRec().findAllByText(label('A-001'))
    expect(call).toHaveLength(2)
    expect(call[0]).toHaveAttribute('title', label('A-001'))
    expect(call[0]).toHaveClass('mono', 'muted')
    expect(call[0]!.previousElementSibling).toHaveTextContent('POST /api/orders')
    expect(within(itemOf(3)).getByText('スタブで差し替え')).toHaveClass('badge', 'warn')
    expect(within(itemOf(2)).queryByText('スタブで差し替え')).not.toBeInTheDocument()
  })

  it('スタブは動いたが結果を差し替えていない記録には、印を付けない', async () => {
    records = [rec(3, 500, 'A-001', true, true), rec(2, 201, 'A-001')]
    const user = userEvent.setup()
    await open(user)
    await inRec().findAllByText(label('A-001'))
    expect(inRec().queryByText('スタブで差し替え')).not.toBeInTheDocument()
    expect(inRec().queryByText(/スタブが動いた/)).not.toBeInTheDocument()
  })

  it('replaced のない古い応答では、stubbed を差し替えとみなして印を付ける', async () => {
    records = [{ ...rec(3, 500, 'A-001'), stubbed: true }, rec(2, 201, 'A-001')]
    const user = userEvent.setup()
    await open(user)
    expect(await within(await waitFor(() => itemOf(3))).findByText('スタブで差し替え')).toHaveClass('badge', 'warn')
  })

  it('差し替えていない stubbed の成功は、スタブなしと同じ扱いで、新しいほうを基準にし、注意は出さない', async () => {
    records = [rec(20, 500, 'A-001'), rec(19, 201, 'A-001', true, true), rec(18, 201, 'A-001')]
    const user = userEvent.setup()
    await open(user)
    expect(baseRadio(19)).toBeChecked()
    expect(note()).toHaveTextContent(/^基準 #19 と比較先 #20 を比べます。$/)
  })

  it('firstCall も stubbed もない古い応答では、何も出さず、今までどおり選ぶ', async () => {
    const user = userEvent.setup()
    await open(user)
    expect(inRec().queryByText(/#place|Service#/)).not.toBeInTheDocument()
    expect(inRec().queryByText('スタブで差し替え')).not.toBeInTheDocument()
    expect(baseRadio(12)).toBeChecked()
    expect(inRec().getByText('基準 #12 と比較先 #13 を比べます。')).toBeInTheDocument()
  })

  it('自動では、引数が同じ成功を、スタブで差し替えていても先に選び、その id を送る。基準のスタブは注意する', async () => {
    records = [rec(20, 500, 'A-001'), rec(19, 201, 'B-002'), rec(18, 201, 'A-001', true)]
    const user = userEvent.setup()
    await open(user)
    expect(baseRadio(18)).toBeChecked()
    expect(targetRadio(20)).toBeChecked()
    expect(note()).toHaveTextContent('基準 #18 と比較先 #20 を比べます。基準に、スタブで差し替えた結果があります。')
    expect(note()).not.toHaveTextContent('引数が違います')
    await user.click(compareButton())
    await inRec().findByRole('region', { name: '比較の結果' })
    const req = calls.find((c) => c.path === '/comparison')!
    expect([req.params.get('base'), req.params.get('target')]).toEqual(['18', '20'])
  })

  it('引数が同じなら、スタブで差し替えていない成功を選び、注意は出さない', async () => {
    records = [rec(20, 500, 'A-001'), rec(19, 201, 'A-001', true), rec(18, 201, 'A-001')]
    const user = userEvent.setup()
    await open(user)
    expect(baseRadio(18)).toBeChecked()
    expect(note()).toHaveTextContent(/^基準 #18 と比較先 #20 を比べます。$/)
  })

  it('引数が違う成功しかなければ、それを選び、引数が違うと知らせる。スタブで差し替えてもいれば両方を知らせる', async () => {
    records = [rec(20, 500, 'A-001'), rec(19, 201, 'B-002')]
    const user = userEvent.setup()
    await open(user)
    expect(baseRadio(19)).toBeChecked()
    expect(note()).toHaveTextContent(/^基準 #19 と比較先 #20 を比べます。引数の値が違います。$/)
    records = [rec(20, 500, 'A-001'), rec(19, 201, 'B-002', true)]
    await user.click(inRec().getByRole('button', { name: '再読込み' }))
    await waitFor(() => expect(note()).toHaveTextContent('引数の値が違います。基準に、スタブで差し替えた結果があります。'))
  })

  it('手で選んだ組でも注意を出す。片方に firstCall がなければ、引数については何も言わない', async () => {
    records = [rec(20, 500, 'A-001'), rec(19, 201, 'B-002', true), rec(18, 201), rec(17, 201, 'A-001')]
    const user = userEvent.setup()
    await open(user)
    expect(baseRadio(17)).toBeChecked()
    await user.click(baseRadio(19))
    await waitFor(() => expect(note()).toHaveTextContent('基準 #19 と比較先 #20 を比べます。引数の値が違います。基準に、スタブで差し替えた結果があります。'))
    await user.click(baseRadio(18))
    await waitFor(() => expect(note()).toHaveTextContent(/^基準 #18 と比較先 #20 を比べます。$/))
    await user.click(baseRadio(17))
    await waitFor(() => expect(note()).toHaveTextContent(/^基準 #17 と比較先 #20 を比べます。$/))
  })

  it('基準だけ手で選ぶと、比較先は最初の呼出しが同じ失敗に合う', async () => {
    records = [rec(20, 500, 'B-002'), rec(19, 500, 'A-001'), rec(18, 201, 'B-002'), rec(17, 201, 'A-001')]
    const user = userEvent.setup()
    await open(user)
    expect(targetRadio(20)).toBeChecked()
    await user.click(baseRadio(17))
    await waitFor(() => expect(targetRadio(19)).toBeChecked())
    expect(note()).toHaveTextContent(/^基準 #17 と比較先 #19 を比べます。$/)
  })
})

describe('記録のタブ: 比較の結果', () => {
  it('候補を最初に、どのメソッドの何が違うかを基準と比較先の値つきで示す', async () => {
    const user = userEvent.setup()
    render(<App />)
    await openRecording(user)
    await inRec().findAllByRole('listitem')
    await compare(user)
    const cand = inRec().getByRole('region', { name: 'スタブの候補' })
    expect(cand).toHaveTextContent('CustomerRepository')
    expect(cand).toHaveTextContent('findByName(String)')
    expect(cand).toHaveTextContent('戻り値が null・空・0・false かどうかが違う')
    expect(cand).toHaveTextContent('Optional.empty')
    expect(cand).toHaveTextContent('Optional[Customer{id=1}]')
    expect(cand).toHaveTextContent('"bob"')
    const region = inRec().getByRole('region', { name: '比較の結果' })
    const all = region.querySelectorAll('section, ol')
    expect(all[0]).toBe(cand) // 候補が先頭
  })

  it.each([
    ['EXCEPTION', '例外が違う', { outcome: 'THREW', exception: { type: 'a.b.Boom', message: 'bang' } }, 'a.b.Boom'],
    ['PRESENCE', '戻り値が null・空・0・false かどうかが違う', { outcome: 'RETURNED', result: '0' }, '0'],
    ['VALUE', '戻り値の値が違う', { outcome: 'RETURNED', result: 'Customer{id=9}' }, 'Customer{id=9}'],
    ['CALL', '呼び出したメソッドが違う', { outcome: 'RETURNED', result: 'x' }, 'x'],
  ])('kind %s を日本語の言葉で示す', async (kind, label, side, shown) => {
    comparison = () =>
      json(200, { ...COMPARISON, differences: [{ kind, base: { index: 1, className: REPO, method: FIND }, target: { index: 1, className: REPO, method: FIND, ...side } }] })
    const user = userEvent.setup()
    render(<App />)
    await openRecording(user)
    await inRec().findAllByRole('listitem')
    await compare(user)
    const cand = inRec().getByRole('region', { name: 'スタブの候補' })
    expect(cand).toHaveTextContent(label)
    expect(cand).toHaveTextContent(shown)
    expect(cand).not.toHaveTextContent(kind)
  })

  it('outsideCalls のときは、記録の外で失敗した可能性と、取消しのスタブを示す', async () => {
    comparison = () => json(200, { base: 12, target: 13, differences: [], outsideCalls: true, rollbackPoints: COMPARISON.rollbackPoints })
    const user = userEvent.setup()
    render(<App />)
    await openRecording(user)
    await inRec().findAllByRole('listitem')
    await compare(user)
    const note = inRec().getByRole('region', { name: '記録した呼出しの外での失敗' })
    expect(note).toHaveTextContent('トランザクションの確定')
    expect(note).toHaveTextContent('取消しのスタブ')
    expect(inRec().queryByRole('region', { name: 'スタブの候補' })).not.toBeInTheDocument()
    expect(inRec().getByRole('button', { name: /^取消しのスタブを用意/ })).toBeInTheDocument()
  })

  it('outsideCalls のときは、候補より先に取消しのスタブを示す', async () => {
    comparison = () => json(200, { ...COMPARISON, differences: [{ ...diffPresence, kind: 'VALUE' }], outsideCalls: true })
    const user = userEvent.setup()
    render(<App />)
    await openRecording(user)
    await inRec().findAllByRole('listitem')
    await compare(user)
    const rollback = inRec().getByRole('region', { name: '更新を取り消す場所' })
    expect(rollback).toHaveTextContent('データベースの外への作用は取り消せないので、別に差し替えてください。')
    const candidate = inRec().getByRole('region', { name: 'スタブの候補' })
    expect(rollback.compareDocumentPosition(candidate) & Node.DOCUMENT_POSITION_FOLLOWING).toBeTruthy()
    expect(candidate).toHaveTextContent('原因ではないことが多くあります')
  })

  it('outsideCalls でも取り消す場所がなければ、そのことを示す', async () => {
    comparison = () => json(200, { base: 12, target: 13, differences: [], outsideCalls: true, rollbackPoints: [] })
    const user = userEvent.setup()
    render(<App />)
    await openRecording(user)
    await inRec().findAllByRole('listitem')
    await compare(user)
    const note = inRec().getByRole('region', { name: '記録した呼出しの外での失敗' })
    expect(note).toHaveTextContent('トランザクションを始めたメソッドは、記録した呼出しの中にありません')
    expect(note).not.toHaveTextContent('取消しのスタブを試してください')
  })

  it('候補の比較先がスタブの値なら、作り直しても直らないことがあると知らせる。例外なら知らせない', async () => {
    const user = userEvent.setup()
    const show = async (target: object, rollbackPoints: object[] = COMPARISON.rollbackPoints) => {
      comparison = () => json(200, { ...COMPARISON, differences: [{ ...diffPresence, target: { ...diffPresence.target, ...target } }], rollbackPoints })
      await compare(user)
      return inRec().getByRole('region', { name: 'スタブの候補' })
    }
    const NOTE = '比較先の結果は、スタブの値です。'
    render(<App />)
    await openRecording(user)
    await inRec().findAllByRole('listitem')

    let candidate = await show({ stubbed: true, replaced: true })
    await waitFor(() => expect(candidate).toHaveTextContent(NOTE))
    expect(candidate).toHaveTextContent('更新を取り消すスタブを試してください')
    expect(within(candidate).getByText('スタブで差し替え')).toHaveClass('badge', 'warn')

    candidate = await show({ stubbed: true, replaced: true }, [])
    await waitFor(() => expect(inRec().getByRole('region', { name: 'スタブの候補' })).not.toHaveTextContent('更新を取り消すスタブ'))
    expect(inRec().getByRole('region', { name: 'スタブの候補' })).toHaveTextContent('作り直しても直りません。スクリプトに書き足してください。')

    for (const target of [{}, { stubbed: true, replaced: false }, { stubbed: true, replaced: true, outcome: 'THREW', result: undefined, exception: { type: 'a.b.E' } }]) {
      await show(target)
      await waitFor(() => expect(inRec().getByRole('region', { name: 'スタブの候補' })).not.toHaveTextContent(NOTE))
    }
  })

  it('取り消す場所が2つ以上あれば、並び順を説明する', async () => {
    const user = userEvent.setup()
    render(<App />)
    await openRecording(user)
    await inRec().findAllByRole('listitem')
    const ORDER = '候補の呼出しを囲むものを、先に並べています。'
    await compare(user)
    expect(inRec().getByRole('region', { name: '更新を取り消す場所' })).not.toHaveTextContent(ORDER)
    comparison = () => json(200, { ...COMPARISON, rollbackPoints: [...COMPARISON.rollbackPoints, { className: REPO, method: FIND }] })
    await compare(user)
    await waitFor(() => expect(inRec().getByRole('region', { name: '更新を取り消す場所' })).toHaveTextContent(ORDER))
  })

  it('戻り値の型の違いでも、基準と同じ結果のスタブを用意できる', async () => {
    comparison = () => json(200, { ...COMPARISON, differences: [{ ...diffPresence, kind: 'TYPE' }] })
    const user = userEvent.setup()
    render(<App />)
    await openRecording(user)
    await inRec().findAllByRole('listitem')
    await compare(user)
    const candidate = inRec().getByRole('region', { name: 'スタブの候補' })
    expect(candidate).toHaveTextContent('戻り値の型が違う')
    expect(within(candidate).getByRole('button', { name: /^基準と同じ結果のスタブを用意/ })).toBeInTheDocument()
  })

  it('違いがなければ、その旨を示す', async () => {
    comparison = () => json(200, { base: 12, target: 13, differences: [], rollbackPoints: [] })
    const user = userEvent.setup()
    render(<App />)
    await openRecording(user)
    await inRec().findAllByRole('listitem')
    await compare(user)
    expect(inRec().getByText(/結果の違いはありません/)).toBeInTheDocument()
    expect(inRec().queryByRole('region', { name: 'スタブの候補' })).not.toBeInTheDocument()
    expect(inRec().queryByRole('button', { name: /スタブを用意/ })).not.toBeInTheDocument()
  })

  it('違いの一覧は終わった順で、候補にだけ印が付く', async () => {
    comparison = () =>
      json(200, {
        ...COMPARISON,
        differences: [
          { kind: 'VALUE', base: { index: 0, className: SVC, method: REGISTER, result: '1' }, target: { index: 0, className: SVC, method: REGISTER, result: '2' } },
          diffPresence,
        ],
        suggested: 1,
      })
    const user = userEvent.setup()
    render(<App />)
    await openRecording(user)
    await inRec().findAllByRole('listitem')
    await compare(user)
    const list = inRec().getByRole('list', { name: '違いの一覧' })
    const items = within(list).getAllByRole('listitem')
    expect(items).toHaveLength(2)
    expect(items[0]).toHaveTextContent('register(String)')
    expect(items[0]).not.toHaveTextContent('候補')
    expect(items[1]).toHaveTextContent('findByName(String)')
    expect(items[1]).toHaveTextContent('候補')
  })

  it('比較の失敗(RECORD_NOT_FOUND)は FailureView で示す', async () => {
    comparison = () => json(404, { code: 'RECORD_NOT_FOUND', message: '記録が消えました' })
    const user = userEvent.setup()
    render(<App />)
    await openRecording(user)
    await inRec().findAllByRole('listitem')
    await user.click(baseRadio(12))
    await user.click(targetRadio(13))
    await user.click(compareButton())
    expect(await inRec().findByText('RECORD_NOT_FOUND', { exact: false })).toBeInTheDocument()
    expect(inRec().getByText(/記録が消えました/)).toBeInTheDocument()
  })
})

describe('記録のタブ: スタブへの橋渡し', () => {
  async function toResult(user: User) {
    render(<App />)
    await openRecording(user)
    await inRec().findAllByRole('listitem')
    await compare(user)
  }

  it('「スタブを用意」は対象のクラスとメソッドを選んでスタブのタブを開き、スクリプトは書き換えない', async () => {
    const user = userEvent.setup()
    await toResult(user)
    await user.click(screen.getByRole('tab', { name: 'スタブ' }))
    await user.click(screen.getByRole('textbox', { name: '戻り値のスクリプト' }))
    await user.keyboard('4242')
    await user.click(screen.getByRole('tab', { name: '記録' }))
    await user.click(within(inRec().getByRole('region', { name: 'スタブの候補' })).getByRole('button', { name: /^スタブを用意/ }))
    expect(screen.getByRole('tab', { name: 'スタブ' })).toHaveAttribute('aria-selected', 'true')
    expect(screen.getByLabelText('クラス')).toHaveValue(REPO)
    await waitFor(() => expect(screen.getByLabelText('メソッド')).toHaveValue(FIND))
    expect(screen.getByLabelText('Bean')).toHaveValue('')
    expect(stubEditorText()).toBe('4242')
    expect(count('PUT', '/stub')).toBe(0)
  })

  it('「スタブを用意」の後は、スタブのタブにフォーカスを移す', async () => {
    const user = userEvent.setup()
    render(<App />)
    await user.click(screen.getByRole('tab', { name: '記録' }))
    await user.click(await screen.findByRole('button', { name: /^内容: #13/ }))
    await user.click((await screen.findAllByRole('button', { name: 'スタブを用意: CustomerRepository#findByName(String)' }))[0]!)
    expect(screen.getByRole('tab', { name: 'スタブ' })).toHaveFocus()
  })

  it('比較先と基準の両側があるときは比較先、比較先がなければ基準のメソッドを使う', async () => {
    comparison = () =>
      json(200, {
        ...COMPARISON,
        differences: [
          { kind: 'CALL',
            base: { index: 0, className: SVC, method: REGISTER },
            target: { index: 0, className: REPO, method: FIND } },
          { kind: 'CALL', base: { index: 3, className: SVC, method: REGISTER } },
        ],
        suggested: 0,
      })
    const user = userEvent.setup()
    await toResult(user)
    const list = inRec().getByRole('list', { name: '違いの一覧' })
    await user.click(within(within(list).getAllByRole('listitem')[1]!).getByRole('button', { name: /^スタブを用意/ }))
    expect(screen.getByLabelText('クラス')).toHaveValue(SVC) // 比較先がないので基準
    await user.click(screen.getByRole('tab', { name: '記録' }))
    await user.click(within(within(list).getAllByRole('listitem')[0]!).getByRole('button', { name: /^スタブを用意/ }))
    expect(screen.getByLabelText('クラス')).toHaveValue(REPO) // 両側があるので比較先
  })

  it('「取消しのスタブを用意」は対象を選び、取消しのスクリプトを入れるが、登録はしない', async () => {
    const user = userEvent.setup()
    await toResult(user)
    await user.click(inRec().getByRole('button', { name: /^取消しのスタブを用意/ }))
    expect(screen.getByRole('tab', { name: 'スタブ' })).toHaveAttribute('aria-selected', 'true')
    expect(screen.getByLabelText('クラス')).toHaveValue(SVC)
    await waitFor(() => expect(screen.getByLabelText('メソッド')).toHaveValue(REGISTER))
    const text = stubEditorText()
    expect(text.split('\n')).toHaveLength(5)
    expect(text.startsWith(ROLLBACK_HEAD + '\nconst result = proceed()\n')).toBe(true)
    expect(text).toContain('tx.flush()')
    expect(text).toContain('tx.setRollbackOnly()')
    expect(text.endsWith('\nresult')).toBe(true)
    await settle()
    expect(count('PUT', '/stub')).toBe(0)
    expect(screen.getByRole('button', { name: '登録' })).toHaveAttribute('aria-disabled', 'false')
  })
})

describe('記録のタブ: 1件の内容', () => {
  it('呼出しを入れ子と、引数・結果・例外・トランザクション・スタブの有無つきで示す', async () => {
    const user = userEvent.setup()
    render(<App />)
    await openRecording(user)
    await inRec().findAllByRole('listitem')
    await user.click(inRec().getByRole('button', { name: /^内容: #13 / }))
    const view = await inRec().findByRole('region', { name: '記録の内容' })
    const rows = await within(view).findAllByRole('listitem')
    expect(rows).toHaveLength(2)
    expect(rows[0]).toHaveTextContent('register(String)')
    expect(rows[0]).toHaveTextContent('"bob"')
    expect(rows[0]).toHaveTextContent('a.b.DuplicateException')
    expect(rows[0]).toHaveTextContent('dup bob')
    expect(rows[0]).toHaveTextContent('トランザクションを開始')
    expect(rows[0]).not.toHaveTextContent('スタブで差し替え')
    expect(rows[0]).not.toHaveTextContent('スタブから元の処理')
    expect(rows[1]).toHaveTextContent('Optional[Customer{id=1}]')
    expect(rows[1]).toHaveTextContent('スタブで差し替え')
    expect(rows[1]).not.toHaveTextContent('スタブから元の処理')
    expect(rows[1]).not.toHaveTextContent('トランザクションを開始')
    expect(rows[0]!.style.getPropertyValue('--depth')).toBe('0')
    expect(rows[1]!.style.getPropertyValue('--depth')).toBe('1')
    await user.click(within(rows[1]!).getByRole('button', { name: /^スタブを用意/ }))
    expect(screen.getByLabelText('クラス')).toHaveValue(REPO)
  })

  it('スタブは動いたが差し替えていない呼出しは、目立たない印「スタブから元の処理」にする。replaced のない古い応答は差し替えとみなす', async () => {
    const [c0, c1] = detail13.calls
    details[13] = {
      ...detail13,
      calls: [{ ...c0, stubbed: true, replaced: false }, { ...c1, replaced: undefined }, { ...c1, index: 2 }],
    }
    const user = userEvent.setup()
    render(<App />)
    await openRecording(user)
    await inRec().findAllByRole('listitem')
    await user.click(inRec().getByRole('button', { name: /^内容: #13 / }))
    const view = await inRec().findByRole('region', { name: '記録の内容' })
    const rows = await within(view).findAllByRole('listitem')
    expect(within(rows[0]!).getByText('スタブから元の処理')).toHaveClass('badge', 'off')
    expect(rows[0]).not.toHaveTextContent('スタブで差し替え')
    expect(within(rows[1]!).getByText('スタブで差し替え')).toHaveClass('badge', 'warn')
    expect(rows[1]).not.toHaveTextContent('スタブから元の処理')
    expect(within(rows[2]!).getByText('スタブで差し替え')).toHaveClass('badge', 'warn')
  })

  it('リクエスト全体が例外で終わっていれば、その例外を示す', async () => {
    details[13] = { ...detail13, exception: { type: 'a.b.CommitException', message: 'dup key' }, calls: [detail12.calls[0]] }
    const user = userEvent.setup()
    render(<App />)
    await user.click(screen.getByRole('tab', { name: '記録' }))
    await user.click(await screen.findByRole('button', { name: /^内容: #13/ }))
    expect(await screen.findByText(/a\.b\.CommitException/)).toHaveTextContent('a.b.CommitException: dup key')
  })

  it('途中までのとき(truncated)は、そのことを示す', async () => {
    details[13] = { ...detail13, truncated: true }
    const user = userEvent.setup()
    render(<App />)
    await openRecording(user)
    await inRec().findAllByRole('listitem')
    await user.click(inRec().getByRole('button', { name: /^内容: #13 / }))
    expect(await inRec().findByText(/途中までです/)).toBeInTheDocument()
  })

  it('内容を取れなかったときは FailureView で示す', async () => {
    details = {}
    const user = userEvent.setup()
    render(<App />)
    await openRecording(user)
    await inRec().findAllByRole('listitem')
    await user.click(inRec().getByRole('button', { name: /^内容: #13 / }))
    expect(await inRec().findByText(/RECORD_NOT_FOUND/)).toBeInTheDocument()
  })
})

describe('記録のタブ: 古い対象アプリと失敗', () => {
  it.each([
    ['code のない 404', () => json(404, { error: 'Not Found' })],
    ['JSON でない 404', () => new Response('<html>404</html>', { status: 404 })],
  ])('%s は、API が見つからないと示し、直した後に取り直せる', async (_n, res) => {
    recordingStatus = res
    const user = userEvent.setup()
    render(<App />)
    await user.click(screen.getByRole('tab', { name: '記録' }))
    expect(await inRec().findByText('対象アプリに sidedoor の API が見つかりません(HTTP 404)')).toBeInTheDocument()
    expect(inRec().getByText(/コンテキストパスを含む/)).toBeInTheDocument()
    expect(inRec().queryByText(/core を新しく/)).not.toBeInTheDocument()
    recordingStatus = null
    await user.click(inRec().getByRole('button', { name: '取り直す' }))
    expect(await inRec().findByText('記録していません')).toBeInTheDocument()
  })

  it('記録の API だけがなければ、対象アプリの core を新しくする必要があると示し、ほかのタブは使える', async () => {
    recordingStatus = () => json(404, { code: 'PATH_NOT_FOUND', message: 'no such path' })
    const user = userEvent.setup()
    render(<App />)
    await user.click(screen.getByRole('tab', { name: '記録' }))
    expect(await inRec().findByText(/core を新しく/)).toBeInTheDocument()
    expect(inRec().queryByRole('button', { name: '記録を始める' })).not.toBeInTheDocument()
    await user.click(screen.getByRole('tab', { name: 'スタブ' }))
    expect(screen.getByRole('button', { name: '登録' })).toBeInTheDocument()
    expect(screen.getByRole('region', { name: 'スタブ一覧' })).toBeInTheDocument()
  })

  it('それ以外の失敗(通信エラーなど)は FailureView で示す', async () => {
    recordingStatus = () => json(502, { code: 'BACKEND_UNAVAILABLE', message: 'down' })
    const user = userEvent.setup()
    render(<App />)
    await user.click(screen.getByRole('tab', { name: '記録' }))
    expect(await inRec().findByText(/BACKEND_UNAVAILABLE/)).toBeInTheDocument()
    expect(inRec().queryByText(/core を新しく/)).not.toBeInTheDocument()
  })
})

describe('記録のタブ: 遅れて届いた応答', () => {
  it('遅れて届いた古い一覧の応答で、新しい一覧を上書きしない', async () => {
    const user = userEvent.setup()
    render(<App />)
    await openRecording(user)
    await inRec().findAllByRole('listitem')
    const g = deferred()
    gate['GET /records'] = g.p
    const old = [summary(1, 'GET /old', 200)]
    const fresh = [summary(2, 'GET /fresh', 200)]
    records = old
    await user.click(inRec().getByRole('button', { name: '再読込み' }))
    records = fresh
    ignoreAbort = true
    await user.click(inRec().getByRole('button', { name: '再読込み' }))
    expect(await inRec().findByText('GET /fresh')).toBeInTheDocument()
    g.release()
    await settle()
    expect(inRec().getByText('GET /fresh')).toBeInTheDocument()
    expect(inRec().queryByText('GET /old')).not.toBeInTheDocument()
  })

  it('比較の応答待ちに選択を変えたら、遅れて届いた応答は表示しない', async () => {
    const user = userEvent.setup()
    render(<App />)
    await openRecording(user)
    await inRec().findAllByRole('listitem')
    await user.click(baseRadio(11))
    await user.click(targetRadio(13))
    const g = deferred()
    gate['GET /comparison'] = g.p
    ignoreAbort = true
    await user.click(compareButton())
    await user.click(baseRadio(12))
    comparison = (b, t) => json(200, { base: Number(b), target: Number(t), differences: [], rollbackPoints: [] })
    await user.click(compareButton())
    expect(await inRec().findByText(/結果の違いはありません/)).toBeInTheDocument()
    g.release()
    await settle()
    expect(inRec().getByText(/結果の違いはありません/)).toBeInTheDocument()
    expect(inRec().queryByRole('region', { name: 'スタブの候補' })).not.toBeInTheDocument()
  })

  it('内容の応答待ちに別の記録を開いたら、遅れて届いた応答は表示しない', async () => {
    const user = userEvent.setup()
    render(<App />)
    await openRecording(user)
    await inRec().findAllByRole('listitem')
    const g = deferred()
    gate['GET /record 13'] = g.p
    ignoreAbort = true
    await user.click(inRec().getByRole('button', { name: /^内容: #13 / }))
    await user.click(inRec().getByRole('button', { name: /^内容: #12 / }))
    const view = await inRec().findByRole('region', { name: '記録の内容' })
    await within(view).findByText('Customer{id=2}')
    g.release()
    await settle()
    expect(within(inRec().getByRole('region', { name: '記録の内容' })).getByText('Customer{id=2}')).toBeInTheDocument()
    expect(inRec().queryByText('a.b.DuplicateException')).not.toBeInTheDocument()
  })
})

describe('記録のタブ: 記録と同じ結果のスタブ', () => {
  const FROM_BASE = '基準と同じ結果のスタブを用意'
  const repoName = 'CustomerRepository#findByName(String)'
  const candidate = () => within(inRec().getByRole('region', { name: 'スタブの候補' }))
  const msgOf = () => document.querySelector<HTMLElement>('#op-panel-stub .op-status')!

  async function toResult(user: User) {
    render(<App />)
    await openRecording(user)
    await inRec().findAllByRole('listitem')
    await compare(user)
  }

  it('候補では主な操作として、基準の呼出しの id と index を送り、スクリプトを入れてスタブのタブを開く(登録はしない)', async () => {
    const user = userEvent.setup()
    await toResult(user)
    const b = candidate().getByRole('button', { name: `${FROM_BASE}: ${repoName}` })
    expect(b).toHaveClass('primary')
    await user.click(b)
    await waitFor(() => expect(screen.getByRole('tab', { name: 'スタブ' })).toHaveAttribute('aria-selected', 'true'))
    const sent = calls.find((c) => c.path === '/record-script')!
    expect([sent.params.get('id'), sent.params.get('call')]).toEqual(['12', '1'])
    expect(screen.getByLabelText('クラス')).toHaveValue(REPO)
    await waitFor(() => expect(screen.getByLabelText('メソッド')).toHaveValue(FIND))
    await waitFor(() => expect(stubEditorText()).toBe(SCRIPT_OK.script))
    expect(screen.getByRole('tab', { name: 'スタブ' })).toHaveFocus()
    expect(msgOf()).toHaveTextContent('確かめたスクリプトを入れました。「登録」を押すと効きます')
    await settle()
    expect(count('PUT', '/stub')).toBe(0)
  })

  it('notes があれば、先頭のコメントを確かめて直すよう示し、notes は重ねて並べない', async () => {
    recordScript = () => json(200, { ...SCRIPT_OK, notes: ['orders は含めていません'] })
    const user = userEvent.setup()
    await toResult(user)
    await user.click(candidate().getByRole('button', { name: new RegExp(`^${FROM_BASE}`) }))
    await waitFor(() => expect(msgOf()).toHaveTextContent('先頭のコメントを確かめ'))
    expect(msgOf().querySelector('.notice')).toHaveClass('warn')
    expect(msgOf()).not.toHaveTextContent('orders')
    expect(msgOf()).not.toHaveTextContent('確かめたスクリプト')
  })

  it('同じ対象に取消しのスタブを用意すると、前のスクリプトについての案内は消える', async () => {
    recordScript = () => json(200, { ...SCRIPT_OK, className: SVC, method: REGISTER })
    const user = userEvent.setup()
    await toResult(user)
    await user.click(candidate().getByRole('button', { name: new RegExp(`^${FROM_BASE}`) }))
    await waitFor(() => expect(msgOf()).toHaveTextContent('確かめたスクリプト'))
    await user.click(screen.getByRole('tab', { name: '記録' }))
    await user.click(inRec().getByRole('button', { name: /^取消しのスタブを用意/ }))
    expect(stubEditorText()).toContain('setRollbackOnly')
    expect(msgOf()).not.toHaveTextContent('確かめたスクリプト')
    expect(msgOf()).toHaveTextContent('更新だけを取り消すスクリプトを入れました。')
  })

  it('outsideCalls の候補では目立たせない。CALL と知らない種類、基準のない違いには出さない', async () => {
    const side = { index: 0, className: SVC, method: REGISTER }
    comparison = () =>
      json(200, {
        ...COMPARISON,
        outsideCalls: true,
        differences: [
          diffPresence,
          { kind: 'CALL', base: side, target: side },
          { kind: 'FUTURE', base: side, target: side },
          { kind: 'VALUE', target: side },
        ],
        suggested: 0,
      })
    const user = userEvent.setup()
    await toResult(user)
    expect(candidate().getByRole('button', { name: new RegExp(`^${FROM_BASE}`) })).not.toHaveClass('primary')
    const items = within(inRec().getByRole('list', { name: '違いの一覧' })).getAllByRole('listitem')
    expect(items).toHaveLength(4)
    expect(within(items[0]!).getByRole('button', { name: new RegExp(`^${FROM_BASE}`) })).toBeInTheDocument()
    for (const i of [1, 2, 3]) expect(within(items[i]!).queryByRole('button', { name: new RegExp(FROM_BASE) })).not.toBeInTheDocument()
  })

  it('記録の内容では、各呼出しに出し、開いている記録の id と呼出しの index を送る', async () => {
    const user = userEvent.setup()
    render(<App />)
    await openRecording(user)
    await user.click(await inRec().findByRole('button', { name: /^内容: #13/ }))
    const buttons = await inRec().findAllByRole('button', { name: /^同じ結果のスタブを用意/ })
    expect(buttons).toHaveLength(2)
    await user.click(buttons[1]!)
    await waitFor(() => expect(screen.getByLabelText('クラス')).toHaveValue(REPO))
    const sent = calls.find((c) => c.path === '/record-script')!
    expect([sent.params.get('id'), sent.params.get('call')]).toEqual(['13', '1'])
  })

  it('読込み中は進行を示して二重に送らず、タブを移すと遅れて届いた応答で画面を動かさない', async () => {
    const g = deferred()
    gate['GET /record-script'] = g.p
    ignoreAbort = true
    const user = userEvent.setup()
    await toResult(user)
    const b = candidate().getByRole('button', { name: new RegExp(`^${FROM_BASE}`) })
    await user.click(b)
    await user.click(b)
    expect(candidate().getByText('スクリプトを作っています…')).toBeInTheDocument()
    expect(b).toHaveAttribute('aria-disabled', 'true')
    expect(count('GET', '/record-script')).toBe(1)
    await user.click(screen.getByRole('tab', { name: '呼出し' }))
    g.release()
    await settle()
    expect(screen.getByRole('tab', { name: '呼出し' })).toHaveAttribute('aria-selected', 'true')
    expect(screen.getByLabelText('クラス')).toHaveValue('')
    await user.click(screen.getByRole('tab', { name: 'スタブ' }))
    expect(stubEditorText()).toBe('')
  })

  it('待っている間に別の記録を開いたら、遅れて届いた応答で画面を動かさない', async () => {
    const g = deferred()
    gate['GET /record-script'] = g.p
    ignoreAbort = true
    const user = userEvent.setup()
    await toResult(user)
    await user.click(candidate().getByRole('button', { name: new RegExp(`^${FROM_BASE}`) }))
    await user.click(inRec().getByRole('button', { name: /^内容: #12 / }))
    g.release()
    await settle()
    expect(screen.getByRole('tab', { name: '記録' })).toHaveAttribute('aria-selected', 'true')
    expect(candidate().queryByText('スクリプトを作っています…')).not.toBeInTheDocument()
  })

  it('失敗(SCRIPT_UNAVAILABLE)は押したボタンの近くに示し、スタブのタブへは移らない', async () => {
    recordScript = () => json(422, { code: 'SCRIPT_UNAVAILABLE', message: 'InputStream は組み立てられません' })
    const user = userEvent.setup()
    await toResult(user)
    await user.click(candidate().getByRole('button', { name: new RegExp(`^${FROM_BASE}`) }))
    expect(await candidate().findByText(/InputStream は組み立てられません/)).toBeInTheDocument()
    expect(screen.getByRole('tab', { name: '記録' })).toHaveAttribute('aria-selected', 'true')
    const items = within(inRec().getByRole('list', { name: '違いの一覧' })).getAllByRole('listitem')
    expect(within(items[0]!).queryByText(/InputStream/)).not.toBeInTheDocument()

    // 比べ直した結果の同じ位置に、前の失敗を残さない。
    await user.click(inRec().getByRole('button', { name: '比べる' }))
    await waitFor(() => expect(count('GET', '/comparison')).toBe(2))
    await waitFor(() => expect(candidate().getByRole('button', { name: new RegExp(`^${FROM_BASE}`) })).toBeInTheDocument())
    expect(inRec().queryByText(/InputStream/)).not.toBeInTheDocument()
  })

  it('古い対象アプリ(PATH_NOT_FOUND)では、core を新しくする必要があると示す', async () => {
    recordScript = () => json(404, { code: 'PATH_NOT_FOUND', message: 'no such path' })
    const user = userEvent.setup()
    await toResult(user)
    await user.click(candidate().getByRole('button', { name: new RegExp(`^${FROM_BASE}`) }))
    expect(await candidate().findByText(/core を新しく/)).toBeInTheDocument()
    expect(candidate().queryByText(/PATH_NOT_FOUND/)).not.toBeInTheDocument()
  })
})

// 自動の取り直し。時間は、setTimeout だけを偽物にして進める(応答の処理は実時間のまま)。
// userEvent は内部で実の setTimeout を待つので、偽物の間は使えない。fireEvent で操作する。
const flush = () =>
  act(async () => {
    for (let i = 0; i < 3; i++) await new Promise((r) => setImmediate(r))
  })
const tick = (ms: number) =>
  act(async () => {
    await vi.advanceTimersByTimeAsync(ms)
    for (let i = 0; i < 3; i++) await new Promise((r) => setImmediate(r))
  })
const fireUser = {
  click: async (el: Element) => {
    fireEvent.click(el)
    await flush()
  },
}
async function openWithTimers() {
  render(<App />)
  await flush()
  await fireUser.click(screen.getByRole('tab', { name: '記録' }))
  return fireUser
}

describe('記録のタブ: 一覧の自動更新', () => {
  const setVisibility = (state: 'visible' | 'hidden') => {
    Object.defineProperty(document, 'visibilityState', { configurable: true, get: () => state })
    act(() => {
      document.dispatchEvent(new Event('visibilitychange'))
    })
  }
  const NEW = summary(14, 'GET /api/new', 200, 1)
  const autoBox = () => inRec().getByRole('checkbox', { name: '自動で更新' })

  const open = openWithTimers

  beforeEach(() => {
    enabled = true
    vi.useFakeTimers({ toFake: ['setTimeout', 'clearTimeout'] })
  })
  afterEach(() => {
    vi.useRealTimers()
    delete (document as { visibilityState?: unknown }).visibilityState
  })

  it('記録中は、操作しなくても2秒ごとに新しい記録が一覧に現れる', async () => {
    await open()
    expect(inRec().getAllByRole('listitem')).toHaveLength(3)
    records = [NEW, ...RECORDS]
    await tick(1999)
    expect(inRec().queryByText('GET /api/new')).not.toBeInTheDocument()
    await tick(1)
    expect(inRec().getByText('GET /api/new')).toBeInTheDocument()
    expect(inRec().getAllByRole('listitem')).toHaveLength(4)
    // 1回で状態と一覧の両方を取る
    expect(count('GET', '/recording')).toBe(2)
    expect(count('GET', '/records')).toBe(2)
  })

  it('最初にタブを開いたときの読込みと二重に要求しない', async () => {
    await open()
    expect(count('GET', '/records')).toBe(1)
    expect(count('GET', '/recording')).toBe(1)
    await tick(1999)
    expect(count('GET', '/records')).toBe(1)
  })

  it('前の応答が終わってから次の2秒を数え、要求をためない。取り直す間も「読込み中…」にしない', async () => {
    await open()
    const g = deferred()
    gate['GET /records'] = g.p
    await tick(2000)
    expect(count('GET', '/records')).toBe(2)
    await tick(10000)
    expect(count('GET', '/records')).toBe(2)
    expect(inRec().queryByText('読込み中…')).not.toBeInTheDocument()
    expect(inRec().getAllByRole('listitem')).toHaveLength(3)
    g.release()
    await flush()
    await tick(1999)
    expect(count('GET', '/records')).toBe(2)
    await tick(1)
    expect(count('GET', '/records')).toBe(3)
  })

  it('記録していない間は要求しない。記録を始めると取り直しが始まる', async () => {
    enabled = false
    const user = await open()
    expect(inRec().getByText('記録していません')).toBeInTheDocument()
    expect(inRec().getByText(/「自動で更新」は、記録中だけ働きます/)).toBeInTheDocument()
    await tick(10000)
    expect(count('GET', '/records')).toBe(1)
    await user.click(inRec().getByRole('button', { name: '記録を始める' }))
    await flush()
    const before = count('GET', '/records')
    await tick(2000)
    expect(count('GET', '/records')).toBe(before + 1)
  })

  it('別のタブの間は要求せず、「記録」に戻るとすぐ取り直す', async () => {
    const user = await open()
    await user.click(screen.getByRole('tab', { name: 'スタブ' }))
    await tick(10000)
    expect(count('GET', '/records')).toBe(1)
    records = [NEW, ...RECORDS]
    await user.click(screen.getByRole('tab', { name: '記録' }))
    await flush()
    expect(count('GET', '/records')).toBe(2)
    expect(count('GET', '/recording')).toBe(2)
    expect(inRec().getByText('GET /api/new')).toBeInTheDocument()
  })

  it('画面が隠れている間は要求せず、画面に戻るとすぐ取り直す', async () => {
    await open()
    setVisibility('hidden')
    await tick(10000)
    expect(count('GET', '/records')).toBe(1)
    setVisibility('visible')
    await flush()
    expect(count('GET', '/records')).toBe(2)
    await tick(2000)
    expect(count('GET', '/records')).toBe(3)
  })

  it('「自動で更新」は初めは入っていて、外している間は要求せず、入れるとすぐ取り直す', async () => {
    const user = await open()
    expect(autoBox()).toBeChecked()
    await user.click(autoBox())
    expect(autoBox()).not.toBeChecked()
    await tick(10000)
    expect(count('GET', '/records')).toBe(1)
    expect(inRec().getByRole('button', { name: '再読込み' })).toBeInTheDocument()
    await user.click(autoBox())
    await flush()
    expect(count('GET', '/records')).toBe(2)
    await tick(2000)
    expect(count('GET', '/records')).toBe(3)
  })

  it('取り直しの応答待ちに条件が外れたら、進行中の要求を捨てる', async () => {
    const user = await open()
    ignoreAbort = true
    const g = deferred()
    gate['GET /records'] = g.p
    records = [NEW]
    await tick(2000)
    await user.click(autoBox())
    g.release()
    await flush()
    expect(inRec().queryByText('GET /api/new')).not.toBeInTheDocument()
    expect(inRec().getAllByRole('listitem')).toHaveLength(3)
  })

  it('対象アプリが再起動して記録が止まり一覧が空になったら、そのとおりに表示する', async () => {
    await open()
    expect(inRec().getByText('記録中')).toBeInTheDocument()
    enabled = false
    records = []
    await tick(2000)
    expect(inRec().getByText('記録していません')).toBeInTheDocument()
    expect(inRec().queryByText('記録中')).not.toBeInTheDocument()
    expect(inRec().getByText(/記録した呼出しがありません/)).toBeInTheDocument()
    // 止まったので、それ以降は取り直さない
    const n = count('GET', '/records')
    await tick(10000)
    expect(count('GET', '/records')).toBe(n)
  })

  it('取り直しのあとも、選択・比較の結果・開いた内容が残り、一覧から消えた記録だけ選択から外れる', async () => {
    const user = await open()
    // 提案と同じ選択は手で選んだことにならないので、別の記録を経て選び直す
    await user.click(baseRadio(11))
    await user.click(baseRadio(12))
    await user.click(targetRadio(11))
    await user.click(targetRadio(13)) // 比較先も手で選ぶ(基準が消えても比較先は動かない)
    await user.click(compareButton())
    await user.click(inRec().getByRole('button', { name: '内容: #12 POST /api/customers/bob' }))
    expect(inRec().getByRole('region', { name: '記録の内容' })).toBeInTheDocument()

    records = [NEW, ...RECORDS]
    await tick(2000)
    expect(inRec().getByText('GET /api/new')).toBeInTheDocument()
    expect(baseRadio(12)).toBeChecked()
    expect(targetRadio(13)).toBeChecked()
    expect(inRec().getByRole('region', { name: '比較の結果' })).toBeInTheDocument()
    expect(inRec().getByRole('region', { name: '記録の内容' })).toBeInTheDocument()

    records = [NEW, RECORDS[0]!, RECORDS[2]!] // #12 が消えた
    await tick(2000)
    expect(inRec().queryByRole('radio', { name: /^基準にする: #12 / })).not.toBeInTheDocument()
    expect(targetRadio(13)).toBeChecked()
    expect(inRec().getByRole('region', { name: '比較の結果' })).toBeInTheDocument()
    expect(inRec().getByRole('region', { name: '記録の内容' })).toBeInTheDocument()
  })

  it('取り直しのあとも、操作の結果の文言が残る', async () => {
    const user = await open()
    await user.click(inRec().getByRole('button', { name: '全消去' }))
    await user.click(inRec().getByRole('button', { name: 'すべて消去する' }))
    await flush()
    expect(inRec().getByText('3 件の記録を消去しました。')).toBeInTheDocument()
    records = [NEW]
    await tick(2000)
    expect(inRec().getByText('GET /api/new')).toBeInTheDocument()
    expect(inRec().getByText('3 件の記録を消去しました。')).toBeInTheDocument()
  })

  it('進行中の手動の「再読込み」は中断せず、その回の取り直しは飛ばす', async () => {
    const user = await open()
    const g = deferred()
    gate['GET /records'] = g.p
    records = [summary(20, 'GET /api/manual', 200)]
    await user.click(inRec().getByRole('button', { name: '再読込み' }))
    expect(count('GET', '/records')).toBe(2)
    await tick(2000)
    expect(count('GET', '/records')).toBe(2) // 飛ばした
    expect(count('GET', '/recording')).toBe(1)
    g.release()
    await flush()
    expect(inRec().getByText('GET /api/manual')).toBeInTheDocument() // 手動の応答は捨てられていない
    await tick(2000)
    expect(count('GET', '/records')).toBe(3)
  })

  it('記録を止める操作の直前に出した自動の取得が遅れて届いても、「記録中」に戻らない', async () => {
    const user = await open()
    ignoreAbort = true
    const g = deferred()
    gate['GET /recording'] = g.p
    await tick(2000) // この時点の応答は enabled: true で、止まったまま
    await user.click(inRec().getByRole('button', { name: '記録を止める' }))
    await flush()
    expect(inRec().getByText('記録していません')).toBeInTheDocument()
    g.release()
    await flush()
    expect(inRec().getByText('記録していません')).toBeInTheDocument()
    expect(inRec().queryByText('記録中')).not.toBeInTheDocument()
  })

  it('全消去の直前に出した自動の取得が遅れて届いても、消した一覧を元に戻さない', async () => {
    const user = await open()
    ignoreAbort = true
    const g = deferred()
    gate['GET /records'] = g.p
    await tick(2000) // この時点の応答は、消す前の3件
    await user.click(inRec().getByRole('button', { name: '全消去' }))
    await user.click(inRec().getByRole('button', { name: 'すべて消去する' }))
    expect(inRec().getByText('3 件の記録を消去しました。')).toBeInTheDocument()
    g.release()
    await flush()
    expect(inRec().queryAllByRole('listitem')).toHaveLength(0)
    expect(inRec().getByText(/記録した呼出しがありません/)).toBeInTheDocument()
  })

  it('一覧の取得が失敗したら示し、取り直しは続けて、次に成功したら消す', async () => {
    await open()
    recordsResponse = () => json(500, { code: 'DOWN', message: '対象アプリに届きません' })
    await tick(2000)
    expect(inRec().getByText(/対象アプリに届きません/)).toBeInTheDocument()
    await tick(2000)
    expect(count('GET', '/records')).toBe(3)
    expect(inRec().getByText(/対象アプリに届きません/)).toBeInTheDocument()
    recordsResponse = null
    records = [NEW]
    await tick(2000)
    expect(inRec().queryByText(/対象アプリに届きません/)).not.toBeInTheDocument()
    expect(inRec().getByText('GET /api/new')).toBeInTheDocument()
  })

  it('状態の取得の失敗は無視し、「記録中」の表示を保つ', async () => {
    await open()
    recordingStatus = () => json(500, { code: 'DOWN', message: '状態が取れません' })
    records = [NEW]
    await tick(2000)
    expect(inRec().queryByText(/状態が取れません/)).not.toBeInTheDocument()
    expect(inRec().getByText('記録中')).toBeInTheDocument()
    expect(inRec().getByText('GET /api/new')).toBeInTheDocument()
  })
})

describe('記録のタブ: 対象アプリの記録が入れ替わったとき', () => {
  const CLOSED = '記録が消されたか、対象アプリが起動し直したので、前の記録の比較の結果と内容を閉じました。'
  // 起動し直した後の、番号は同じでも別の記録。
  const RESTARTED = RECORDS.map((r) => ({ ...r, startedAt: '2026-12-24T11:00:00.000+09:00', request: 'POST /api/other' }))
  const comparisonView = () => inRec().queryByRole('region', { name: '比較の結果' })
  const detailView = () => inRec().queryByRole('region', { name: '記録の内容' })

  async function withTimers(body: () => Promise<void>) {
    enabled = true
    vi.useFakeTimers({ toFake: ['setTimeout', 'clearTimeout'] })
    try {
      render(<App />)
      await flush()
      await fireUser.click(screen.getByRole('tab', { name: '記録' }))
      await fireUser.click(baseRadio(12))
      await fireUser.click(targetRadio(13))
      await fireUser.click(compareButton())
      await fireUser.click(inRec().getByRole('button', { name: /^内容: #13 / }))
      expect(comparisonView()).toBeInTheDocument()
      expect(detailView()).toBeInTheDocument()
      await body()
    } finally {
      vi.useRealTimers()
    }
  }

  it('番号が振り直されて別の記録になったら、比較の結果・内容・手での選択を捨て、理由を示す', async () => {
    await withTimers(async () => {
      vi.mocked(reveal).mockClear()
      records = RESTARTED
      await tick(2000)
      expect(comparisonView()).not.toBeInTheDocument()
      expect(detailView()).not.toBeInTheDocument()
      expect(inRec().getByText(CLOSED)).toHaveClass('notice', 'warn')
      expect(reveal).toHaveBeenCalledTimes(1)
      expect(vi.mocked(reveal).mock.calls[0]![0]).toContainElement(inRec().getByText(CLOSED))
      expect(inRec().queryByRole('button', { name: '自動で選び直す' })).not.toBeInTheDocument()
      expect(inRec().getByText(/^同じリクエストの成功\(基準\)と失敗\(比較先\)を選んであります。/)).toBeInTheDocument()
    })
  })

  it('一覧が空になっても閉じる', async () => {
    await withTimers(async () => {
      records = []
      await tick(2000)
      expect(comparisonView()).not.toBeInTheDocument()
      expect(detailView()).not.toBeInTheDocument()
      expect(inRec().getByText(CLOSED)).toBeInTheDocument()
    })
  })

  it('古い記録が上限で押し出されただけなら、開いたままにする', async () => {
    await withTimers(async () => {
      records = [summary(114, 'GET /api/new', 200, 1), summary(113, 'GET /api/new', 200, 1)]
      await tick(2000)
      expect(inRec().getAllByText('GET /api/new')).toHaveLength(2)
      expect(comparisonView()).toBeInTheDocument()
      expect(detailView()).toBeInTheDocument()
      expect(inRec().queryByText(CLOSED)).not.toBeInTheDocument()
    })
  })

  it('何も開いていなければ、入れ替わっても何も知らせない', async () => {
    const user = userEvent.setup()
    render(<App />)
    await openRecording(user)
    await inRec().findAllByRole('listitem')
    records = RESTARTED
    await user.click(inRec().getByRole('button', { name: '再読込み' }))
    await inRec().findAllByText('POST /api/other')
    expect(inRec().queryByText(CLOSED)).not.toBeInTheDocument()
  })

  it('自動で取り直していない間は、スクリプトを作るときに確かめ、入れ替わっていれば入れない', async () => {
    const user = userEvent.setup()
    render(<App />)
    await openRecording(user)
    await inRec().findAllByRole('listitem')
    await compare(user)
    records = RESTARTED
    await user.click(inRec().getAllByRole('button', { name: /^基準と同じ結果のスタブを用意/ })[0]!)
    expect(await inRec().findByText(CLOSED)).toBeInTheDocument()
    expect(comparisonView()).not.toBeInTheDocument()
    expect(screen.getByRole('tab', { name: '記録' })).toHaveAttribute('aria-selected', 'true')
    expect(inRec().getAllByText('POST /api/other').length).toBeGreaterThan(0)
  })

  it('自動で取り直していない間に記録が増えただけなら、スクリプトを入れ、一覧は動かさない', async () => {
    const user = userEvent.setup()
    render(<App />)
    await openRecording(user)
    await inRec().findAllByRole('listitem')
    await compare(user)
    records = [summary(14, 'GET /api/new', 200, 1), ...RECORDS]
    await user.click(inRec().getAllByRole('button', { name: /^基準と同じ結果のスタブを用意/ })[0]!)
    await waitFor(() => expect(stubEditorText()).toBe(SCRIPT_OK.script))
    await user.click(screen.getByRole('tab', { name: '記録' }))
    expect(inRec().queryByText('GET /api/new')).not.toBeInTheDocument()
  })
})

describe('記録のタブ: 結果を見える位置へ寄せる', () => {
  const open = openWithTimers
  const revealedEl = (n: number) => vi.mocked(reveal).mock.calls[n]![0] as HTMLElement

  beforeEach(() => {
    enabled = true
    vi.useFakeTimers({ toFake: ['setTimeout', 'clearTimeout'] })
  })
  afterEach(() => vi.useRealTimers())

  it('比べた結果が出たときにだけ動き、自動の取り直しやタブの往復では動かない', async () => {
    const user = await open()
    await user.click(baseRadio(12))
    await user.click(targetRadio(13))
    expect(reveal).not.toHaveBeenCalled()
    await user.click(compareButton())
    await flush()
    expect(reveal).toHaveBeenCalledTimes(1)
    expect(revealedEl(0)).toContainElement(inRec().getByRole('region', { name: '比較の結果' }))

    records = [summary(14, 'GET /api/new', 200), ...RECORDS]
    await tick(2000)
    expect(inRec().getByText('GET /api/new')).toBeInTheDocument()
    await user.click(screen.getByRole('tab', { name: 'スタブ' }))
    await user.click(screen.getByRole('tab', { name: '記録' }))
    await flush()
    expect(reveal).toHaveBeenCalledTimes(1)
  })

  it('比較が失敗したときにも動く', async () => {
    comparison = () => json(404, { code: 'RECORD_NOT_FOUND', message: 'gone' })
    const user = await open()
    await user.click(baseRadio(12))
    await user.click(targetRadio(13))
    await user.click(compareButton())
    await flush()
    expect(reveal).toHaveBeenCalledTimes(1)
    expect(revealedEl(0)).toHaveTextContent('gone')
  })

  it('比べている間に別のタブへ移っていたら動かさない', async () => {
    const user = await open()
    await user.click(baseRadio(12))
    await user.click(targetRadio(13))
    const g = deferred()
    gate['GET /comparison'] = g.p
    await user.click(compareButton())
    await user.click(screen.getByRole('tab', { name: 'スタブ' }))
    g.release()
    await flush()
    await user.click(screen.getByRole('tab', { name: '記録' }))
    await flush()
    expect(reveal).not.toHaveBeenCalled()
  })

  it('「内容」を開いたとき(読込みが終わったとき)にだけ動き、自動の取り直しでは動かない', async () => {
    const user = await open()
    const g = deferred()
    gate['GET /record 13'] = g.p
    await user.click(inRec().getByRole('button', { name: '内容: #13 POST /api/customers/bob' }))
    await flush()
    expect(reveal).not.toHaveBeenCalled() // 読込み中
    g.release()
    await flush()
    expect(reveal).toHaveBeenCalledTimes(1)
    expect(revealedEl(0)).toBe(inRec().getByRole('region', { name: '記録の内容' }))
    await tick(4000)
    expect(count('GET', '/records')).toBeGreaterThan(1)
    expect(reveal).toHaveBeenCalledTimes(1)
  })

  it('「内容」の取得が失敗したときにも動く', async () => {
    details = {}
    const user = await open()
    await user.click(inRec().getByRole('button', { name: '内容: #13 POST /api/customers/bob' }))
    await flush()
    expect(reveal).toHaveBeenCalledTimes(1)
    expect(revealedEl(0)).toBe(inRec().getByRole('region', { name: '記録の内容' }))
  })
})

describe('記録のタブ: スクリプトの形の選択', () => {
  const FROM_BASE = '基準と同じ結果のスタブを用意'
  const COND_TEXT = '記録と同じ引数のときだけこの結果を返し、ほかの引数では元の処理を行います。'
  const ALWAYS_TEXT = '引数によらず、いつもこの結果を返すので、ほかの処理でも、元の処理を行わなくなります。'
  const COMBINED_TEXT = '登録済みのスクリプトに、この引数の分を書き足しています。'
  const REPLACE_TEXT = '登録すると、いまのスタブと置き換わります。'
  const L_COMBINED = '登録済みのスクリプトに書き足す'
  const L_COND = 'この引数のときだけ返す'
  const L_ALWAYS = 'いつも返す'
  const COND = {
    ...SCRIPT_OK,
    script: '// cond\nrecorded()',
    conditional: true,
    unconditional: { script: '// uncond\n({id: 1})', notes: [] as string[] },
  }
  const COMBINED = { ...COND, registered: true, combined: { script: '// combined\nrecorded()', notes: [] as string[] } }
  const candidate = () => within(inRec().getByRole('region', { name: 'スタブの候補' }))
  const msgOf = () => document.querySelector<HTMLElement>('#op-panel-stub .op-status')!
  const radio = (name: string) => screen.queryByRole('radio', { name })
  const group = () => screen.queryByRole('group', { name: 'スクリプトの形' })
  const radios = () => (group() ? within(group()!).getAllByRole('radio').map((r) => r.closest('label')!.textContent) : [])
  const sentScript = () => calls.filter((c) => c.path === '/record-script').at(-1)!.params

  async function prepare(user: User, until: string = L_ALWAYS) {
    render(<App />)
    await openRecording(user)
    await inRec().findAllByRole('listitem')
    await compare(user)
    await user.click(candidate().getByRole('button', { name: new RegExp(`^${FROM_BASE}`) }))
    await screen.findByRole('radio', { name: until })
  }
  const typeInStub = async (user: User, text: string) => {
    await user.click(screen.getByRole('textbox', { name: '戻り値のスクリプト' }))
    await user.keyboard(text)
  }

  it('比較の結果からは、比較先の記録と呼出しの index も送る', async () => {
    recordScript = () => json(200, COND)
    const user = userEvent.setup()
    await prepare(user)
    expect(Object.fromEntries(sentScript())).toEqual({ id: '12', call: '1', target: '13', targetCall: '1' })
  })

  it('比較先の呼出しが別のメソッドなら、target は送らない', async () => {
    recordScript = () => json(200, COND)
    comparison = () =>
      json(200, { ...COMPARISON, differences: [{ ...diffPresence, target: { ...diffPresence.target, method: REGISTER } }] })
    const user = userEvent.setup()
    await prepare(user)
    expect(Object.fromEntries(sentScript())).toEqual({ id: '12', call: '1' })
  })

  it('比較先の呼出しがなければ、target は送らない', async () => {
    recordScript = () => json(200, COND)
    comparison = () => json(200, { ...COMPARISON, differences: [{ kind: 'PRESENCE', base: diffPresence.base }] })
    const user = userEvent.setup()
    await prepare(user)
    expect(Object.fromEntries(sentScript())).toEqual({ id: '12', call: '1' })
  })

  it('記録の内容からは、target を送らない', async () => {
    recordScript = () => json(200, COND)
    const user = userEvent.setup()
    render(<App />)
    await openRecording(user)
    await user.click(await inRec().findByRole('button', { name: /^内容: #13/ }))
    const buttons = await inRec().findAllByRole('button', { name: /^同じ結果のスタブを用意/ })
    await user.click(buttons[1]!)
    await screen.findByRole('radio', { name: L_ALWAYS })
    expect(Object.fromEntries(sentScript())).toEqual({ id: '13', call: '1' })
  })

  it('形が2つなら、文言のすぐ下に「スクリプトの形」の組を出し、条件つきの形を初めから選ぶ', async () => {
    recordScript = () => json(200, COND)
    const user = userEvent.setup()
    await prepare(user)
    expect(radios()).toEqual([L_COND, L_ALWAYS])
    expect(radio(L_COND)).toBeChecked()
    expect(radio(L_ALWAYS)).not.toBeChecked()
    expect(group()!.tagName).toBe('FIELDSET')
    expect(msgOf().nextElementSibling).toBe(group())
    expect(msgOf()).toHaveTextContent(`確かめたスクリプトを入れました。${COND_TEXT}「登録」を押すと効きます。`)
    expect(msgOf().querySelector('.notice')).toHaveClass('ok')
    expect(stubEditorText()).toBe(COND.script)
  })

  describe('引数の違うリクエストと比べたとき', () => {
    const WIDE_TEXT = '引数の違うリクエストと比べたので、値の違う引数を条件から外しています。残りの引数が同じなら、ほかの処理にもこの結果を返します。'
    const first = (name: string) => ({ className: SVC, method: REGISTER, arguments: [`"${name}"`] })
    const different = (baseName: string, targetArg: string) => {
      records = [{ ...RECORDS[0]!, firstCall: first('bob') }, { ...RECORDS[1]!, firstCall: first(baseName) }]
      comparison = () => json(200, { ...COMPARISON, differences: [{ ...diffPresence, base: { ...diffPresence.base, arguments: ['"alice"'] }, target: { ...diffPresence.target, arguments: [targetArg] } }] })
    }

    it('条件つきの形では、ほかの処理にも効くことを注意の色で示す。いつも返す形の文言は変えない', async () => {
      recordScript = () => json(200, COND)
      different('alice', '"bob"')
      const user = userEvent.setup()
      await prepare(user)
      expect(msgOf()).toHaveTextContent(`確かめたスクリプトを入れました。${WIDE_TEXT}「登録」を押すと効きます。`)
      expect(msgOf()).not.toHaveTextContent(COND_TEXT)
      expect(msgOf().querySelector('.notice')).toHaveClass('warn')
      await user.click(radio(L_ALWAYS)!)
      await waitFor(() => expect(msgOf()).toHaveTextContent(`確かめたスクリプトを入れました。${ALWAYS_TEXT}「登録」を押すと効きます。`))
      expect(msgOf()).not.toHaveTextContent(WIDE_TEXT)
    })

    it('書き足した形でも示す', async () => {
      recordScript = () => json(200, COMBINED)
      different('alice', '"bob"')
      const user = userEvent.setup()
      await prepare(user, L_COMBINED)
      expect(msgOf()).toHaveTextContent(`確かめたスクリプトを入れました。${COMBINED_TEXT}${WIDE_TEXT}「登録」を押すと効きます。`)
      expect(msgOf().querySelector('.notice')).toHaveClass('warn')
    })

    it('スタブを当てる呼出しの引数が同じか、最初の呼出しの引数が同じなら、いつもの文言のまま', async () => {
      recordScript = () => json(200, COND)
      different('alice', '"alice"')
      const user = userEvent.setup()
      await prepare(user)
      expect(msgOf()).toHaveTextContent(`確かめたスクリプトを入れました。${COND_TEXT}「登録」を押すと効きます。`)
      expect(msgOf().querySelector('.notice')).toHaveClass('ok')
      different('bob', '"bob"')
      await user.click(screen.getByRole('tab', { name: '記録' }))
      await user.click(inRec().getAllByRole('button', { name: '再読込み' })[0]!)
      await compare(user)
      await user.click(candidate().getByRole('button', { name: new RegExp(`^${FROM_BASE}`) }))
      await waitFor(() => expect(msgOf()).toHaveTextContent(COND_TEXT))
      expect(msgOf()).not.toHaveTextContent(WIDE_TEXT)
    })
  })

  it('書き足した形があれば、先頭に並べて初めから選び、そのスクリプトと説明を入れる(緑)', async () => {
    recordScript = () => json(200, COMBINED)
    const user = userEvent.setup()
    await prepare(user, L_COMBINED)
    expect(radios()).toEqual([L_COMBINED, L_COND, L_ALWAYS])
    expect(radio(L_COMBINED)).toBeChecked()
    expect(stubEditorText()).toBe(COMBINED.combined.script)
    expect(msgOf()).toHaveTextContent(`確かめたスクリプトを入れました。${COMBINED_TEXT}「登録」を押すと効きます。`)
    expect(msgOf()).not.toHaveTextContent(REPLACE_TEXT)
    expect(msgOf().querySelector('.notice')).toHaveClass('ok')
  })

  it('書き足した形に notes があれば、注意の文言になる', async () => {
    recordScript = () => json(200, { ...COMBINED, combined: { script: '// c', notes: ['orders は含めていません'] } })
    const user = userEvent.setup()
    await prepare(user, L_COMBINED)
    expect(msgOf()).toHaveTextContent(`注意があります。${COMBINED_TEXT}`)
    expect(msgOf().querySelector('.notice')).toHaveClass('warn')
  })

  it('いつも返す形がなければ(書き足しと条件つきの2つ)、その2つだけ並べる', async () => {
    recordScript = () => json(200, { ...COMBINED, unconditional: undefined })
    const user = userEvent.setup()
    await prepare(user, L_COMBINED)
    expect(radios()).toEqual([L_COMBINED, L_COND])
  })

  it('形が1つだけなら、ラジオボタンの組を出さない', async () => {
    recordScript = () => json(200, { ...SCRIPT_OK, conditional: false })
    const user = userEvent.setup()
    render(<App />)
    await openRecording(user)
    await inRec().findAllByRole('listitem')
    await compare(user)
    await user.click(candidate().getByRole('button', { name: new RegExp(`^${FROM_BASE}`) }))
    await waitFor(() => expect(stubEditorText()).toBe(SCRIPT_OK.script))
    await settle()
    expect(group()).toBeNull()
    expect(screen.queryByRole('radio', { name: L_ALWAYS })).toBeNull()
  })

  it('スクリプトを入れたとき・選び直したときは、「登録」と説明とラジオボタンを見える位置へ寄せる。対象を選ぶだけなら動かさない', async () => {
    recordScript = () => json(200, COND)
    const user = userEvent.setup()
    await prepare(user)
    const op = () => vi.mocked(reveal).mock.calls.map((c) => c[0] as HTMLElement).filter((e) => e.closest('#op-panel-stub'))
    await waitFor(() => expect(op()).toHaveLength(1))
    expect(op()[0]).toContainElement(screen.getByRole('button', { name: '登録' }))
    expect(op()[0]).toContainElement(msgOf())
    expect(op()[0]).toContainElement(group())
    await user.click(radio(L_ALWAYS)!)
    await waitFor(() => expect(op()).toHaveLength(2))
    await user.click(screen.getByRole('tab', { name: '記録' }))
    await user.click(candidate().getByRole('button', { name: /^スタブを用意/ }))
    await settle()
    expect(op()).toHaveLength(2)
  })

  it('notes のある条件つきの形では、注意の文言に説明を加える', async () => {
    recordScript = () => json(200, { ...COND, notes: ['orders は含めていません'] })
    const user = userEvent.setup()
    await prepare(user)
    expect(msgOf()).toHaveTextContent(`注意があります。${COND_TEXT}`)
    expect(msgOf().querySelector('.notice')).toHaveClass('warn')
  })

  it('選ぶとエディタと文言と色が替わり、フォーカスは選んだラジオボタンに残り、往復できる。登録はしない', async () => {
    recordScript = () => json(200, COMBINED)
    const user = userEvent.setup()
    await prepare(user, L_COMBINED)
    await user.click(radio(L_ALWAYS)!)
    await waitFor(() => expect(stubEditorText()).toBe(COMBINED.unconditional.script))
    expect(radio(L_ALWAYS)).toBeChecked()
    expect(radio(L_ALWAYS)).toHaveFocus()
    expect(msgOf()).toHaveTextContent(`確かめたスクリプトを入れました。${ALWAYS_TEXT}${REPLACE_TEXT}`)
    expect(msgOf()).not.toHaveTextContent('ほかの引数')
    expect(msgOf().querySelector('.notice')).toHaveClass('warn') // ほかの処理に影響するので、注意の色にする
    await user.click(radio(L_COND)!)
    await waitFor(() => expect(stubEditorText()).toBe(COMBINED.script))
    expect(msgOf()).toHaveTextContent(`${COND_TEXT}${REPLACE_TEXT}`)
    expect(msgOf().querySelector('.notice')).toHaveClass('warn') // 登録済みなので、置き換わる
    expect(radio(L_COND)).toHaveFocus()
    await user.click(radio(L_COMBINED)!)
    await waitFor(() => expect(stubEditorText()).toBe(COMBINED.combined.script))
    expect(msgOf()).toHaveTextContent(COMBINED_TEXT)
    expect(msgOf().querySelector('.notice')).toHaveClass('ok')
    expect(radio(L_COMBINED)).toHaveFocus()
    await settle()
    expect(count('PUT', '/stub')).toBe(0)
  })

  it('矢印キーでも選べる', async () => {
    recordScript = () => json(200, COND)
    const user = userEvent.setup()
    await prepare(user)
    radio(L_COND)!.focus()
    await user.keyboard('{ArrowDown}')
    await waitFor(() => expect(stubEditorText()).toBe(COND.unconditional.script))
    expect(radio(L_ALWAYS)).toBeChecked()
    expect(radio(L_ALWAYS)).toHaveFocus()
    await user.keyboard('{ArrowUp}')
    await waitFor(() => expect(stubEditorText()).toBe(COND.script))
    expect(radio(L_COND)).toBeChecked()
  })

  it('いつも返す形に notes があれば、注意の文言に替わる', async () => {
    recordScript = () => json(200, { ...COND, unconditional: { script: '// u', notes: ['orders は含めていません'] } })
    const user = userEvent.setup()
    await prepare(user)
    await user.click(radio(L_ALWAYS)!)
    await waitFor(() => expect(msgOf()).toHaveTextContent(`注意があります。${ALWAYS_TEXT}`))
    expect(msgOf().querySelector('.notice')).toHaveClass('warn')
    await user.click(radio(L_COND)!)
    await waitFor(() => expect(msgOf()).toHaveTextContent(`確かめたスクリプトを入れました。${COND_TEXT}`))
  })

  it('registered が true なら、条件つきの形にも「置き換わる」と加え、注意の色にする', async () => {
    recordScript = () => json(200, { ...COND, registered: true })
    const user = userEvent.setup()
    await prepare(user)
    expect(msgOf()).toHaveTextContent(`確かめたスクリプトを入れました。${COND_TEXT}${REPLACE_TEXT}「登録」を押すと効きます。`)
    expect(msgOf().querySelector('.notice')).toHaveClass('warn')
    await user.click(radio(L_ALWAYS)!)
    await waitFor(() => expect(msgOf()).toHaveTextContent(`${ALWAYS_TEXT}${REPLACE_TEXT}`))
  })

  it('registered が false なら、置き換わるとは加えない', async () => {
    recordScript = () => json(200, { ...COND, registered: false })
    const user = userEvent.setup()
    await prepare(user)
    expect(msgOf()).not.toHaveTextContent(REPLACE_TEXT)
    expect(msgOf().querySelector('.notice')).toHaveClass('ok')
  })

  it('registered が true で形が1つ(いつも返す)でも、置き換わると示す', async () => {
    recordScript = () => json(200, { ...SCRIPT_OK, conditional: false, registered: true })
    const user = userEvent.setup()
    render(<App />)
    await openRecording(user)
    await inRec().findAllByRole('listitem')
    await compare(user)
    await user.click(candidate().getByRole('button', { name: new RegExp(`^${FROM_BASE}`) }))
    await waitFor(() => expect(msgOf()).toHaveTextContent(`${ALWAYS_TEXT}${REPLACE_TEXT}`))
    expect(msgOf().querySelector('.notice')).toHaveClass('warn')
    expect(group()).toBeNull()
  })

  it('エディタを直したら、ラジオボタンを出さない。直した内容を元に戻せば、また出る', async () => {
    recordScript = () => json(200, COND)
    const user = userEvent.setup()
    await prepare(user)
    await typeInStub(user, 'x')
    await waitFor(() => expect(group()).toBeNull())
    await user.keyboard('{Backspace}')
    expect(await screen.findByRole('radio', { name: L_ALWAYS })).toBeInTheDocument()
  })

  it('選び直した形を直したときも、ラジオボタンを出さない', async () => {
    recordScript = () => json(200, COND)
    const user = userEvent.setup()
    await prepare(user)
    await user.click(radio(L_ALWAYS)!)
    await waitFor(() => expect(stubEditorText()).toBe(COND.unconditional.script))
    await typeInStub(user, 'x')
    await waitFor(() => expect(group()).toBeNull())
  })

  it('引数のあるメソッドで条件のない形なら、「いつも返す」と示し、ラジオボタンは出さない', async () => {
    recordScript = () => json(200, { ...SCRIPT_OK, conditional: false })
    const user = userEvent.setup()
    render(<App />)
    await openRecording(user)
    await inRec().findAllByRole('listitem')
    await compare(user)
    await user.click(candidate().getByRole('button', { name: new RegExp(`^${FROM_BASE}`) }))
    await waitFor(() => expect(msgOf()).toHaveTextContent(`確かめたスクリプトを入れました。${ALWAYS_TEXT}「登録」を押すと効きます。`))
    expect(msgOf().querySelector('.notice')).toHaveClass('warn')
    expect(group()).toBeNull()
    expect(msgOf()).not.toHaveTextContent(REPLACE_TEXT)
  })

  it('引数のないメソッドと、conditional のない古い応答では、形の説明を加えない', async () => {
    recordScript = () => json(200, { ...SCRIPT_OK, method: 'findAll()', conditional: false })
    const user = userEvent.setup()
    render(<App />)
    await openRecording(user)
    await inRec().findAllByRole('listitem')
    await compare(user)
    await user.click(candidate().getByRole('button', { name: new RegExp(`^${FROM_BASE}`) }))
    await waitFor(() => expect(msgOf()).toHaveTextContent('確かめたスクリプトを入れました。「登録」を押すと効きます。'))
    expect(msgOf()).not.toHaveTextContent('引数')
    expect(msgOf().querySelector('.notice')).toHaveClass('ok')
    expect(group()).toBeNull()
  })

  it('registered のない古い応答では、今までどおり(何も加えず、色も変えない)', async () => {
    recordScript = () => json(200, SCRIPT_OK)
    const user = userEvent.setup()
    render(<App />)
    await openRecording(user)
    await inRec().findAllByRole('listitem')
    await compare(user)
    await user.click(candidate().getByRole('button', { name: new RegExp(`^${FROM_BASE}`) }))
    await waitFor(() => expect(msgOf()).toHaveTextContent('確かめたスクリプトを入れました。「登録」を押すと効きます。'))
    expect(msgOf()).not.toHaveTextContent('置き換わります')
    expect(msgOf().querySelector('.notice')).toHaveClass('ok')
  })

  it('対象が替わると、ラジオボタンは消える', async () => {
    recordScript = () => json(200, COND)
    const user = userEvent.setup()
    await prepare(user)
    // 別の対象のスタブを用意する(前の対象の形の選択は、新しい対象には出さない)。
    await user.click(screen.getByRole('tab', { name: '記録' }))
    await user.click(await inRec().findByRole('button', { name: /^内容: #13/ }))
    const view = () => within(inRec().getByRole('region', { name: '記録の内容' }))
    await user.click(await view().findByRole('button', { name: /^スタブを用意: CustomerService#/ }))
    await waitFor(() => expect(screen.getByLabelText('クラス')).toHaveValue(SVC))
    expect(group()).toBeNull()
    await user.click(screen.getByRole('tab', { name: '記録' }))
    await user.click(await view().findByRole('button', { name: /^スタブを用意: CustomerRepository#/ }))
    await waitFor(() => expect(screen.getByLabelText('クラス')).toHaveValue(REPO))
    expect(group()).toBeNull()
  })

  it('登録すると、ラジオボタンは消える', async () => {
    recordScript = () => json(200, COND)
    const user = userEvent.setup()
    await prepare(user)
    await waitFor(() => expect(screen.getByRole('button', { name: '登録' })).toHaveAttribute('aria-disabled', 'false'))
    await user.click(screen.getByRole('button', { name: '登録' }))
    expect(await screen.findByText('登録しました。')).toBeInTheDocument()
    expect(group()).toBeNull()
  })

  it('一覧から別のスタブを選ぶと、ラジオボタンは消える', async () => {
    recordScript = () => json(200, COND)
    stubList = [{ className: SVC, method: REGISTER, script: '1' }]
    const user = userEvent.setup()
    await prepare(user)
    await user.click(await within(screen.getByRole('region', { name: 'スタブ一覧' })).findByTitle(`${SVC}#${REGISTER}`))
    await waitFor(() => expect(stubEditorText()).toBe('1'))
    expect(group()).toBeNull()
  })

  it('記録の内容から別のスクリプトを入れると、ラジオボタンは新しい形のものになる', async () => {
    recordScript = () => json(200, COND)
    const user = userEvent.setup()
    await prepare(user)
    recordScript = () => json(200, SCRIPT_OK)
    await user.click(screen.getByRole('tab', { name: '記録' }))
    await user.click(await inRec().findByRole('button', { name: /^内容: #13/ }))
    await user.click((await inRec().findAllByRole('button', { name: /^同じ結果のスタブを用意/ }))[1]!)
    await waitFor(() => expect(stubEditorText()).toBe(SCRIPT_OK.script))
    expect(group()).toBeNull()
  })

  it('スクリーンリーダー向けの通知(role=status)に、ラジオボタンを含めない', async () => {
    recordScript = () => json(200, COND)
    const user = userEvent.setup()
    await prepare(user)
    expect(radio(L_COND)!.closest('[role="status"]')).toBeNull()
  })

  it('比べるの案内は、同じ引数のときに結果を返すと説明する', async () => {
    const user = userEvent.setup()
    render(<App />)
    await openRecording(user)
    await inRec().findAllByRole('listitem')
    await compare(user)
    expect(candidate().getByText(/基準と同じ引数のときに、基準の結果を返すスクリプトを作ります。「スタブを用意」は、対象を選ぶだけで、スクリプトは変えません。/)).toBeInTheDocument()
  })
})

describe('記録のタブ: 長い例外のメッセージの畳み', () => {
  const LONG = `${'x'.repeat(250)}END`
  const withMessage = (message: string, target = 13) => {
    const d = structuredClone(detail13)
    d.calls[0]!.exception!.message = message
    ;(d as any).exception = { type: 'a.b.DuplicateException', message }
    details[target] = d
  }
  const openDetail = async (user: User) => {
    render(<App />)
    await openRecording(user)
    await inRec().findAllByRole('listitem')
    await user.click(inRec().getByRole('button', { name: /^内容: #13 / }))
    return await inRec().findByRole('region', { name: '記録の内容' })
  }
  const toggles = (root: HTMLElement) => within(root).queryAllByRole('button', { name: /^例外の(全文|先頭だけ)を表示$/ })

  it('閾値以下のメッセージは、そのまま示し、ボタンを出さない', async () => {
    withMessage('x'.repeat(200))
    const user = userEvent.setup()
    const region = await openDetail(user)
    expect(await within(region).findAllByText(`: ${'x'.repeat(200)}`)).toHaveLength(2)
    expect(toggles(region)).toHaveLength(0)
  })

  it('1文字超えると畳み、ボタンの開閉で全文と先頭が替わる。aria-expanded が追い、フォーカスはボタンに残る', async () => {
    withMessage('x'.repeat(201))
    const user = userEvent.setup()
    const region = await openDetail(user)
    await within(region).findByText(`: ${'x'.repeat(160)}…`)
    const btns = toggles(region)
    expect(btns).toHaveLength(1) // 記録そのものの例外は畳まない
    const b = btns[0]!
    expect(b).toHaveTextContent('全文を表示')
    expect(b).toHaveAttribute('aria-expanded', 'false')
    await user.click(b)
    await waitFor(() => expect(b).toHaveAttribute('aria-expanded', 'true'))
    expect(b).toHaveTextContent('先頭だけを表示')
    expect(b).toHaveAccessibleName('例外の先頭だけを表示')
    expect(b).toHaveFocus()
    expect(within(region).getAllByText(`: ${'x'.repeat(201)}`)).toHaveLength(2)
    await user.click(b)
    await waitFor(() => expect(b).toHaveAttribute('aria-expanded', 'false'))
    expect(b).toHaveFocus()
    expect(within(region).getAllByText(`: ${'x'.repeat(201)}`)).toHaveLength(1)
  })

  it('行数だけが超えるときも畳む。先頭の3行だけを示し、型名は畳まない', async () => {
    withMessage('l1\nl2\nl3\nl4\nl5')
    const user = userEvent.setup()
    const region = await openDetail(user)
    await waitFor(() => expect(toggles(region)).toHaveLength(1))
    const call = within(region).getAllByRole('listitem')[0]!
    expect(call.textContent).toContain('a.b.DuplicateException: l1\nl2\nl3…')
    expect(call.textContent).not.toContain('l4')
  })

  it('リクエスト全体の例外は、長くても畳まずに全文を示す', async () => {
    withMessage(LONG)
    const user = userEvent.setup()
    const region = await openDetail(user)
    const whole = await within(region).findByText(`: ${LONG}`)
    expect(whole).toHaveClass('exception-message')
    expect(whole.closest('li')).toBeNull() // 呼出しの中ではない
    // 呼出しの例外は、畳んだまま。
    expect(within(region).getByText(`: ${'x'.repeat(160)}…`).closest('li')).not.toBeNull()
    expect(toggles(region)).toHaveLength(1)
  })

  it('引数と戻り値は、長くても畳まない', async () => {
    const d = structuredClone(detail13)
    d.calls[0]!.arguments = [`"${'a'.repeat(300)}"`]
    d.calls[1]!.result = 'r'.repeat(300)
    details[13] = d
    const user = userEvent.setup()
    const region = await openDetail(user)
    await within(region).findByText(`"${'a'.repeat(300)}"`)
    expect(within(region).getByText('r'.repeat(300))).toBeInTheDocument()
    expect(toggles(region)).toHaveLength(0)
  })

  it('一覧が自動で更新されても、開いた例外は開いたまま', async () => {
    withMessage(LONG)
    enabled = true
    vi.useFakeTimers({ toFake: ['setTimeout', 'clearTimeout'] })
    try {
      render(<App />)
      await flush()
      await fireUser.click(screen.getByRole('tab', { name: '記録' }))
      await fireUser.click(inRec().getByRole('button', { name: /^内容: #13 / }))
      const region = inRec().getByRole('region', { name: '記録の内容' })
      await fireUser.click(toggles(region)[0]!)
      expect(within(region).getAllByText(`: ${LONG}`)).toHaveLength(2) // 記録そのものの分を含む
      records = [summary(14, 'GET /api/new', 200, 1), ...RECORDS]
      await tick(2000)
      expect(inRec().getByText('GET /api/new')).toBeInTheDocument()
      expect(toggles(region)[0]).toHaveAttribute('aria-expanded', 'true')
      expect(within(region).getAllByText(`: ${LONG}`)).toHaveLength(2) // 記録そのものの分を含む
    } finally {
      vi.useRealTimers()
    }
  })

  it('別の記録を開き直すと、畳んだ状態から始める', async () => {
    withMessage(LONG)
    const user = userEvent.setup()
    const region = await openDetail(user)
    await user.click((await within(region).findAllByRole('button', { name: '例外の全文を表示' }))[0]!)
    await user.click(inRec().getByRole('button', { name: /^内容: #12 / }))
    await user.click(await inRec().findByRole('button', { name: /^内容: #13 / }))
    const again = await inRec().findByRole('region', { name: '記録の内容' })
    await waitFor(() => expect(toggles(again)[0]).toHaveAttribute('aria-expanded', 'false'))
  })

  it('比べ直して別のメッセージになると、畳んだ状態から始める', async () => {
    const mk = (message: string) => ({
      kind: 'EXCEPTION',
      base: { index: 0, className: SVC, method: REGISTER, arguments: ['"bob"'], outcome: 'RETURNED', result: 'ok' },
      target: { index: 0, className: SVC, method: REGISTER, arguments: ['"bob"'], outcome: 'THREW', exception: { type: 'a.b.E', message } },
    })
    comparison = () => json(200, { ...COMPARISON, differences: [mk(LONG)] })
    const user = userEvent.setup()
    render(<App />)
    await openRecording(user)
    await inRec().findAllByRole('listitem')
    await compare(user)
    const view = () => inRec().getByRole('region', { name: '比較の結果' })
    await user.click((await within(view()).findAllByRole('button', { name: '例外の全文を表示' }))[0]!)
    await within(view()).findByText(`: ${LONG}`)
    comparison = () => json(200, { ...COMPARISON, differences: [mk(`${LONG}2`)] })
    await user.click(compareButton())
    await within(view()).findAllByText(`: ${'x'.repeat(160)}…`)
    const after = within(view()).getAllByRole('button', { name: '例外の全文を表示' })
    expect(after.length).toBeGreaterThan(0)
    for (const b of after) expect(b).toHaveAttribute('aria-expanded', 'false')
  })
})

describe('記録のタブ: 更新を取り消した印', () => {
  const ORDER = 'a.b.OrderService'
  const PLACE = 'place(java.lang.String, java.lang.String, int)'
  const first = (a: string) => ({ className: ORDER, method: PLACE, arguments: [`"${a}"`, '"C001"', '1'] })
  const rec = (id: number, status: number, extra: Partial<RecordSummary> = {}): RecordSummary => ({
    ...summary(id, 'POST /api/orders', status),
    firstCall: first('A-001'),
    ...extra,
  })
  const itemOf = (id: number) =>
    inRec().getAllByRole('listitem').find((li) => within(li).queryByRole('radio', { name: new RegExp(`^基準にする: #${id} `) }))!
  const note = () => inRec().getByText(/を比べます。/)
  const msgOf = () => document.querySelector<HTMLElement>('#op-panel-stub .op-status')!
  const revealedEl = (n: number) => vi.mocked(reveal).mock.calls[n]![0] as HTMLElement
  const NOTE_TEXT = '更新だけを取り消すスクリプトを入れました。決済やメールの送信のような、データベースの外への作用は取り消せないので、別に差し替えてください。「登録」を押すと効きます。'

  async function open(user: User) {
    render(<App />)
    await openRecording(user)
    await inRec().findAllByRole('listitem')
  }

  it('一覧では、rolledBack が true の行にだけ印を付ける', async () => {
    records = [rec(3, 201, { rolledBack: true }), rec(2, 201)]
    const user = userEvent.setup()
    await open(user)
    await waitFor(() => expect(within(itemOf(3)).getByText('更新を取り消し')).toHaveClass('badge', 'warn'))
    expect(within(itemOf(2)).queryByText('更新を取り消し')).not.toBeInTheDocument()
  })

  it('差し替えの印と両方付くときは、ステータス、差し替え、取消しの順に並べる', async () => {
    records = [rec(3, 201, { stubbed: true, replaced: true, rolledBack: true }), rec(2, 201)]
    const user = userEvent.setup()
    await open(user)
    const meta = await waitFor(() => within(itemOf(3)).getByText('更新を取り消し').parentElement!)
    const badges = Array.from(meta.querySelectorAll('.badge')).map((b) => b.textContent)
    expect(badges).toEqual(['201', 'スタブで差し替え', '更新を取り消し'])
  })

  it('rolledBack があっても、基準と比較先の自動の選択と注意は変わらない', async () => {
    records = [rec(20, 500), rec(19, 201, { rolledBack: true }), rec(18, 201)]
    const user = userEvent.setup()
    await open(user)
    await waitFor(() => expect(baseRadio(19)).toBeChecked())
    expect(targetRadio(20)).toBeChecked()
    expect(note()).toHaveTextContent(/^基準 #19 と比較先 #20 を比べます。$/)
  })

  it('記録の内容では、rolledBack が true の呼出しにだけ印を付ける', async () => {
    const [c0, c1] = detail13.calls
    details[13] = { ...detail13, calls: [{ ...c0, outcome: 'RETURNED', result: 'ok', rolledBack: true }, c1] }
    const user = userEvent.setup()
    await open(user)
    await user.click(inRec().getByRole('button', { name: /^内容: #13 / }))
    const view = await inRec().findByRole('region', { name: '記録の内容' })
    const rows = await within(view).findAllByRole('listitem')
    expect(within(rows[0]!).getByText('更新を取り消し')).toHaveClass('badge', 'warn')
    expect(within(rows[1]!).queryByText('更新を取り消し')).not.toBeInTheDocument()
  })

  it('トランザクションが中で始まった呼出しには、始めた呼出しとは別の印を付ける', async () => {
    const [c0, c1] = detail13.calls
    details[13] = { ...detail13, calls: [{ ...c0, transaction: undefined, transactionInside: true }, { ...c1, transaction: undefined }] }
    const user = userEvent.setup()
    await open(user)
    await user.click(inRec().getByRole('button', { name: /^内容: #13 / }))
    const view = await inRec().findByRole('region', { name: '記録の内容' })
    const rows = await within(view).findAllByRole('listitem')
    expect(within(rows[0]!).getByText('中でトランザクションを開始')).toHaveClass('badge', 'info')
    expect(within(rows[0]!).queryByText('トランザクションを開始')).not.toBeInTheDocument()
    expect(within(rows[1]!).queryByText(/トランザクションを開始/)).not.toBeInTheDocument()
  })

  it('トランザクションが中で始まる場所では、外側にトランザクションを作るスクリプトと、その説明を入れる', async () => {
    comparison = () => json(200, { ...COMPARISON, rollbackPoints: [{ className: SVC, method: REGISTER, transactionInside: true }] })
    const user = userEvent.setup()
    await open(user)
    await compare(user)
    await user.click(inRec().getByRole('button', { name: /^取消しのスタブを用意/ }))
    await waitFor(() => expect(stubEditorText()).toBe(ROLLBACK_INSIDE_SCRIPT))
    expect(screen.getByLabelText('クラス')).toHaveValue(SVC)
    await waitFor(() => expect(msgOf()).toHaveTextContent('メソッドの中で始まるトランザクションを、外側の1つにまとめて取り消します。'))
    expect(msgOf()).toHaveTextContent('確定をきっかけに動く処理(監査の記録など)は動きません。')
    expect(msgOf()).toHaveTextContent('データベースの外への作用は取り消せない')
    expect(msgOf().querySelector('.notice')).toHaveClass('warn')
  })

  describe('取消しのスタブの説明', () => {
    const prepareRollback = async (user: User) => {
      await open(user)
      await compare(user)
      await user.click(inRec().getByRole('button', { name: /^取消しのスタブを用意/ }))
      await waitFor(() => expect(stubEditorText()).toContain('setRollbackOnly'))
    }

    it('用意すると警告の説明が出て、ラジオボタンは出さず、見える位置へ寄せる', async () => {
      const user = userEvent.setup()
      await prepareRollback(user)
      await waitFor(() => expect(msgOf()).toHaveTextContent(NOTE_TEXT))
      expect(msgOf().querySelector('.notice')).toHaveClass('warn')
      expect(screen.queryByRole('group', { name: 'スクリプトの形' })).not.toBeInTheDocument()
      expect(screen.queryByRole('radio', { name: /いつも返す/ })).not.toBeInTheDocument()
      // 比較の結果を見せた1回のあと、スタブの操作の場所を見せる。
      await waitFor(() => expect(reveal).toHaveBeenCalledTimes(2))
      expect(revealedEl(1)).toContainElement(msgOf())
    })

    it('エディタを直しても説明は残る(記録から作ったスクリプトと同じ。外への作用の注意は、直しても変わらない)', async () => {
      const user = userEvent.setup()
      await prepareRollback(user)
      await waitFor(() => expect(msgOf()).toHaveTextContent(NOTE_TEXT))
      await user.click(screen.getByRole('textbox', { name: '戻り値のスクリプト' }))
      await user.keyboard('edited')
      await waitFor(() => expect(stubEditorText()).toContain('edited'))
      expect(msgOf()).toHaveTextContent(NOTE_TEXT)
    })

    it('登録すると、登録の文言に替わる', async () => {
      const user = userEvent.setup()
      await prepareRollback(user)
      await waitFor(() => expect(msgOf()).toHaveTextContent(NOTE_TEXT))
      await user.click(screen.getByRole('button', { name: '登録' }))
      expect(await screen.findByText('登録しました。')).toBeInTheDocument()
      expect(msgOf()).not.toHaveTextContent('取り消すスクリプト')
    })
  })
})
