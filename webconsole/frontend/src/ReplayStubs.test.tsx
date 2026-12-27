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
import { type FakeServer, backendDown, installFakeServer } from './testing/fakeServer'
import { type User, deferred, json, list, panel, settle, stubEditor } from './testing/helpers'
import type { ListedRecord, ReplayPlan, ReplayStub, SuggestedPair } from './types'

// 成功した記録と同じ結果にするスタブを、まとめて登録する。比較の結果と、記録の内容の両方で使う。
const GATEWAY = 'a.b.PaymentGateway'
const ORDERS = 'a.b.OrderRepository'
const CUSTOMERS = 'a.b.CustomerRepository'
const CHARGE = 'charge(java.lang.String)'
const INSERT = 'insert(a.b.Order)'
const FIND = 'find(java.lang.String)'

const stub = (call: number, className: string, method: string, extra: Partial<ReplayStub> = {}): ReplayStub => ({
  call, className, method, recommended: true, form: 'CONDITIONAL', script: `// ${method}`, notes: [], warnings: [], ...extra,
})
const PLAN: ReplayPlan = {
  stubs: [
    stub(2, CUSTOMERS, FIND, { name: 'C1', recommended: false }),
    stub(6, GATEWAY, CHARGE, { name: 'A-1', difference: 'EXCEPTION', notes: ['paidAt を含めていません'], warnings: ['ほかのリクエストにも返します'] }),
    stub(7, ORDERS, INSERT, { difference: 'CALL', form: 'UNCONDITIONAL' }),
  ],
  unavailable: [
    { call: 9, className: 'a.b.Files', method: 'open()', difference: 'CALL', reason: 'InputStream は作れません' },
    { call: 1, className: 'a.b.Files', method: 'stat()', reason: 'Stat は作れません' },
  ],
}

const record = (id: number, status: number, extra: Partial<ListedRecord> = {}): ListedRecord => ({
  id, startedAt: '2026-12-24T10:00:05.123+09:00', request: 'POST /api/orders', status, callCount: 1, ...extra,
})
const FAILED = record(13, 409, { suggestedBase: 12 })
const SUCCEEDED = record(12, 201, { suggestedTarget: 13 })
const side = { index: 6, className: GATEWAY, method: CHARGE, arguments: ['"A-1"'], outcome: 'RETURNED' as const, result: 'Receipt{}' }
const DIFFERENCE = { kind: 'EXCEPTION', base: side, target: { ...side, outcome: 'THREW', result: undefined, exception: { type: 'a.b.Paid' } } }

let server: FakeServer
let records: ListedRecord[]
let suggested: SuggestedPair
let comparison: object
let plan: () => Response
let exception: object | undefined

beforeEach(() => {
  records = [FAILED, SUCCEEDED]
  suggested = { base: 12, target: 13 }
  comparison = {}
  plan = () => json(200, PLAN)
  exception = undefined
  server = installFakeServer()
  const byClass: Record<string, string> = { [GATEWAY]: CHARGE, [ORDERS]: INSERT, [CUSTOMERS]: FIND }
  server.handlers['GET /methods'] = ({ params }) => {
    const className = params.get('className')!
    const method = byClass[className]!
    return json(200, { methods: [{ method, shortMethod: method, returnType: 'void', declaringClass: className }] })
  }
  server.handlers['GET /recording'] = () => json(200, { enabled: false, masked: [] })
  server.handlers['GET /records'] = () => json(200, { records, suggested })
  server.handlers['GET /record'] = ({ params }) => {
    const found = records.find((r) => r.id === Number(params.get('id')))!
    return json(200, { ...found, exception, calls: [{ ...side, depth: 0 }] })
  }
  server.handlers['GET /comparison'] = ({ params }) =>
    json(200, { base: Number(params.get('base')), target: Number(params.get('target')), differences: [DIFFERENCE], suggested: 0, rollbackPoints: [], ...comparison })
  server.handlers['GET /replay'] = () => plan()
})
afterEach(() => vi.unstubAllGlobals())

const recording = () => within(document.getElementById('op-panel-record')!)
const region = () => recording().getByRole('region', { name: 'まとめてスタブにする' })
const inRegion = () => within(region())
const candidate = () => within(recording().getByRole('region', { name: 'スタブの候補' }))
const registerButton = () => inRegion().getByRole('button', { name: /件のスタブを登録$/ })
const candidateButton = () => candidate().getByRole('button', { name: /^基準と同じ結果のスタブを用意/ })
const checkbox = (name: RegExp) => inRegion().getByRole('checkbox', { name })
const puts = () => server.calls.filter((c) => c.key === 'PUT /stub').map((c) => [c.params.get('className'), c.params.get('method'), c.params.get('name'), c.body.script])
const replays = () => server.calls.filter((c) => c.key === 'GET /replay').map((c) => Object.fromEntries(c.params))
const MADE_ONE = [GATEWAY, CHARGE, 'A-1', `// ${CHARGE}`]
const MADE_TWO = [ORDERS, INSERT, null, `// ${INSERT}`]
const FOUND = [CUSTOMERS, FIND, 'C1', `// ${FIND}`]

async function openTab() {
  const user = userEvent.setup()
  render(<App />)
  await user.click(screen.getByRole('tab', { name: '記録' }))
  await recording().findAllByRole('listitem')
  return user
}
async function compare(user: User) {
  await user.click(recording().getByRole('button', { name: '比べる' }))
  await recording().findByRole('region', { name: '比較の結果' })
}
async function openCompared() {
  const user = await openTab()
  await compare(user)
  return user
}
async function openDetail(id: number) {
  const user = await openTab()
  await user.click(recording().getByRole('button', { name: new RegExp(`^内容: #${id} `) }))
  await recording().findByRole('region', { name: '記録の内容' })
  await settle()
  return user
}
/** 描き直す前に、続けて2回押す(fireEvent を2回呼ぶと、間に描き直しが入る)。 */
const pressTwice = (button: HTMLElement) => act(() => { button.click(); button.click() })
const makeButton = () => recording().queryByRole('button', { name: 'この記録をまとめてスタブにする' })

describe('比較の結果: まとめてスタブにする', () => {
  it('勧めるものだけを初めから選び、上から順に登録する。結果を知らせ、一覧に反映する', async () => {
    const user = await openCompared()
    expect(replays()).toEqual([{ base: '12', target: '13' }])
    expect(checkbox(/PaymentGateway#charge\(String\) @A-1/)).toBeChecked()
    expect(checkbox(/OrderRepository#insert\(Order\)$/)).toBeChecked()
    expect(inRegion().getByRole('checkbox', { name: /CustomerRepository/, hidden: true })).not.toBeChecked()
    expect(registerButton()).toHaveTextContent('2件のスタブを登録')
    await user.click(registerButton())
    const done = await inRegion().findByText('2件のスタブを登録しました。同じリクエストをもう一度送ってください。')
    expect(done.closest('[role="status"]')).not.toBeNull()
    expect(puts()).toEqual([MADE_ONE, MADE_TWO])
    await waitFor(() => expect(within(list()).getAllByRole('listitem')).toHaveLength(2))
    expect(server.calls.at(-1)!.key).toBe('GET /stubs')
  })

  it('登録したものに効かない見込みのものがあれば、件数を添えて、注意にする', async () => {
    const user = await openCompared()
    const put = server.handlers['PUT /stub']!
    server.handlers['PUT /stub'] = async (c) => {
      const r = await put(c)
      return c.params.get('method') === INSERT ? json(200, { ...(await r.json()), ineffective: 'final です' }) : r
    }
    await user.click(registerButton())
    const text = '2件のスタブを登録しました。同じリクエストをもう一度送ってください。うち1件は、効かない見込みです。スタブ一覧で理由を確かめてください。'
    expect((await inRegion().findByText(text)).closest('.notice')).toHaveClass('warn')
  })

  it('いちばん上に出して主なボタンにし、1つずつ確かめる候補は、その下に目立たせずに残す', async () => {
    await openCompared()
    expect(registerButton()).toHaveClass('primary')
    expect(candidateButton()).not.toHaveClass('primary')
    expect(candidate().getByText('まとめて登録せずに、原因を1つずつ確かめたいときは、こちらから作ります。')).toBeInTheDocument()
    const result = recording().getByRole('region', { name: '比較の結果' })
    expect(result.querySelector('section')).toBe(region())
  })

  it('違いの種類、いつも返すこと、注意、スクリプト、作れなかったものを示す', async () => {
    await openCompared()
    const [charge, insert] = within(inRegion().getByRole('list', { name: '登録を勧めるスタブ' })).getAllByRole('listitem')
    expect(charge).toHaveTextContent('例外が違う')
    expect(charge).not.toHaveTextContent('いつも返す')
    expect(within(charge!).getByText('注意: paidAt を含めていません')).toHaveClass('notice', 'warn')
    expect(within(charge!).getByText('注意: ほかのリクエストにも返します')).toHaveClass('notice', 'warn')
    expect(within(charge!).getByText(`// ${CHARGE}`).closest('details')).not.toHaveAttribute('open')
    expect(insert).toHaveTextContent('失敗したときは行われなかった')
    expect(insert).toHaveTextContent('いつも返す')
    // 読み上げでも、違いの種類が分かる。
    expect(checkbox(/PaymentGateway/)).toHaveAccessibleDescription('例外が違う')
    const others = inRegion().getByText('差し替えなくてよいと見込んだもの(1件)').closest('details')!
    expect(others).not.toHaveAttribute('open')
    expect(others).toHaveTextContent('結果は同じ')
    // 失敗した記録と違いのないものは、原因ではないので出さない。
    const unavailable = inRegion().getByRole('list', { name: '作れなかったもの' })
    expect(unavailable).toHaveTextContent('Files#open() InputStream は作れません')
    expect(unavailable).not.toHaveTextContent('stat')
  })

  it('勧めないものを足し、勧めるものを外せる。1つも選んでいなければ登録できない', async () => {
    const user = await openCompared()
    await user.click(checkbox(/OrderRepository/))
    expect(registerButton()).toHaveTextContent('1件のスタブを登録')
    await user.click(checkbox(/PaymentGateway/))
    expect(registerButton()).toHaveAttribute('aria-disabled', 'true')
    expect(inRegion().getByText('登録するスタブを選んでください。')).toBeInTheDocument()
    await user.click(registerButton())
    expect(puts()).toEqual([])
    await user.click(checkbox(/PaymentGateway/))
    await user.click(inRegion().getByText('差し替えなくてよいと見込んだもの(1件)'))
    await user.click(checkbox(/CustomerRepository/))
    await user.click(registerButton())
    await inRegion().findByText(/^2件のスタブを登録しました。/)
    expect(puts()).toEqual([MADE_ONE, FOUND])
  })

  it('途中で失敗したら、そこで止め、登録した件数と、失敗したものと理由を示す。登録した分は一覧に出る', async () => {
    const user = await openCompared()
    await user.click(inRegion().getByText('差し替えなくてよいと見込んだもの(1件)'))
    await user.click(checkbox(/CustomerRepository/))
    const put = server.handlers['PUT /stub']!
    server.handlers['PUT /stub'] = (c) => (c.params.get('className') === ORDERS ? json(422, { code: 'SCRIPT_ERROR', message: '書き間違い' }) : put(c))
    await user.click(registerButton())
    const text = await inRegion().findByText('1件を登録しました。2件目の OrderRepository#insert(Order) を登録できませんでした。')
    expect(text.closest('[role="status"]')).toHaveTextContent('書き間違い')
    expect(puts()).toEqual([MADE_ONE, MADE_TWO]) // 3件目は送らない
    await waitFor(() => expect(within(list()).getAllByRole('listitem')).toHaveLength(1))
    expect(registerButton()).toHaveAttribute('aria-disabled', 'false')
  })

  it('1件目で失敗したら、登録した件数は書かない', async () => {
    server.handlers['PUT /stub'] = () => backendDown()
    const user = await openCompared()
    await user.click(registerButton())
    expect(await inRegion().findByText('1件目の PaymentGateway#charge(String)@A-1 を登録できませんでした。')).toBeInTheDocument()
    expect(puts()).toEqual([MADE_ONE])
  })

  it('描き直す前に続けて2回押しても、1回だけ登録する。登録の最中は、ほかの登録や解除も受け付けない', async () => {
    server.stubs = [{ className: 'app.Svc', method: 'a()', script: '1' }]
    await openCompared()
    const g = deferred()
    server.gate[`PUT /stub ${INSERT}`] = g.p
    const button = registerButton()
    pressTwice(button)
    await inRegion().findByText('2件のスタブを登録中…')
    await waitFor(() => expect(puts()).toEqual([MADE_ONE, MADE_TWO]))
    expect(button).toHaveAttribute('aria-disabled', 'true')
    expect(within(list()).getByRole('button', { name: '解除: Svc#a()' })).toHaveAttribute('aria-disabled', 'true')
    fireEvent.click(button)
    g.release()
    await inRegion().findByText(/^2件のスタブを登録しました。/)
    expect(puts()).toHaveLength(2)
  })

  it('ほかの解除の最中は、登録できない', async () => {
    server.stubs = [{ className: 'app.Svc', method: 'a()', script: '1' }]
    const user = await openCompared()
    const g = deferred()
    server.gate['DELETE /stub a()'] = g.p
    await user.click(within(list()).getByRole('button', { name: '解除: Svc#a()' }))
    expect(registerButton()).toHaveAttribute('aria-disabled', 'true')
    g.release()
    await waitFor(() => expect(registerButton()).toHaveAttribute('aria-disabled', 'false'))
  })

  it('登録した後も残り、もう一度押すと、同じ名前のものを置き換える', async () => {
    const user = await openCompared()
    for (const n of [2, 4]) {
      await user.click(registerButton())
      await waitFor(() => expect(puts()).toHaveLength(n))
      await inRegion().findByText(/^2件のスタブを登録しました。/)
    }
    expect(server.stubs).toHaveLength(2)
    await waitFor(() => expect(within(list()).getAllByRole('listitem')).toHaveLength(2))
  })

  it('まとめて登録したことを、スタブのタブで書いている対象の、ほかでの変更と取り違えない', async () => {
    server.stubs = [{ className: GATEWAY, method: CHARGE, name: 'A-1', script: 'old' }]
    const user = await openCompared()
    await user.click(within(list()).getByRole('button', { name: /^charge/ }))
    await user.click(stubEditor())
    await user.keyboard('mine')
    await user.click(screen.getByRole('tab', { name: '記録' }))
    await user.click(registerButton())
    await inRegion().findByText(/^2件のスタブを登録しました。/)
    await settle()
    expect(panel()).toHaveTextContent('エディタの内容と異なります。')
    expect(panel()).not.toHaveTextContent('ほかで登録内容が変わりました')
  })

  it('「スタブのタブで直す」は、その1つの名前とスクリプトを入れて開く。直したものを上書きしないよう、選択から外す', async () => {
    const user = await openCompared()
    await user.click(inRegion().getByRole('button', { name: 'スタブのタブで直す: PaymentGateway#charge(String)@A-1' }))
    expect(screen.getByRole('tab', { name: 'スタブ' })).toHaveAttribute('aria-selected', 'true')
    expect(screen.getByLabelText('クラス')).toHaveValue(GATEWAY)
    expect(screen.getByLabelText('スタブの名前(任意)')).toHaveValue('A-1')
    expect(EditorView.findFromDOM(stubEditor())!.state.doc.toString()).toBe(`// ${CHARGE}`)
    expect(panel()).toHaveTextContent('先頭のコメントを確かめ、必要なら直してから登録してください。')
    expect(puts()).toEqual([])
    await user.click(screen.getByRole('tab', { name: '記録' }))
    expect(checkbox(/PaymentGateway/)).not.toBeChecked()
    expect(registerButton()).toHaveTextContent('1件のスタブを登録')
  })
})

describe('比較の結果: 組が替わったとき', () => {
  const NEXT: ReplayPlan = { stubs: [stub(3, CUSTOMERS, FIND, { name: 'C2', difference: 'PRESENCE' })], unavailable: [] }
  const useNext = () => {
    records = [record(14, 409, { suggestedBase: 12 }), ...records]
    suggested = { base: 12, target: 14 }
    plan = () => json(200, NEXT)
  }

  it('前の組のものなら主なボタンにせず、比べ直すと、前の選択と文言を残さずに新しい組のものに替わる', async () => {
    const user = await openCompared()
    await user.click(registerButton())
    await inRegion().findByText(/^2件のスタブを登録しました。/)
    useNext()
    await user.click(recording().getByRole('button', { name: '再読込み' }))
    await recording().findByText(/^この結果は、前に比べた #12 と #13 のものです。/)
    expect(registerButton()).not.toHaveClass('primary')
    expect(registerButton()).toHaveAttribute('aria-disabled', 'false')
    expect(inRegion().getByText('前に比べた組のものです。「比べる」を押すと、いまの組のものに替わります。')).toBeInTheDocument()
    await compare(user)
    await waitFor(() => expect(registerButton()).toHaveTextContent('1件のスタブを登録'))
    expect(registerButton()).toHaveClass('primary')
    expect(inRegion().queryByText(/^前に比べた組のものです。/)).toBeNull()
    expect(inRegion().queryByText(/登録しました/)).toBeNull()
    expect(inRegion().queryByRole('checkbox', { name: /PaymentGateway/ })).toBeNull()
    await user.click(registerButton())
    await inRegion().findByText(/^1件のスタブを登録しました。/)
    expect(puts().slice(2)).toEqual([[CUSTOMERS, FIND, 'C2', `// ${FIND}`]])
  })

  it('待っている間に選び直したら、遅れて届いた前の組の応答は出さない', async () => {
    server.ignoreAbort = true
    useNext()
    const old = PLAN
    plan = () => json(200, old)
    const user = await openTab()
    const g = deferred()
    server.gate['GET /replay'] = g.p
    await user.click(recording().getByRole('button', { name: '比べる' }))
    await user.click(recording().getByRole('radio', { name: /^比較先にする: #13 / }))
    plan = () => json(200, NEXT)
    await compare(user)
    expect(registerButton()).toHaveTextContent('1件のスタブを登録')
    g.release()
    await settle()
    expect(registerButton()).toHaveTextContent('1件のスタブを登録')
    expect(inRegion().queryByRole('checkbox', { name: /PaymentGateway/ })).toBeNull()
    expect(replays()).toEqual([{ base: '12', target: '14' }, { base: '12', target: '13' }])
  })
})

describe('比較の結果: まとめて登録するものがないとき', () => {
  const plain = () => {
    expect(recording().queryByRole('region', { name: 'まとめてスタブにする' })).toBeNull()
    expect(candidate().queryByText(/^まとめて登録せずに/)).toBeNull()
  }

  it('勧めるものがなければ出さず、候補のボタンを主なボタンのままにする', async () => {
    plan = () => json(200, { stubs: PLAN.stubs.map((s) => ({ ...s, recommended: false })), unavailable: PLAN.unavailable })
    await openCompared()
    plain()
    expect(candidateButton()).toHaveClass('primary')
  })

  it('記録した呼出しの外で失敗したときも出さない', async () => {
    comparison = { outsideCalls: true }
    await openCompared()
    plain()
    expect(recording().getByRole('region', { name: '記録した呼出しの外での失敗' })).toBeInTheDocument()
  })

  it('取得に失敗したら、理由を小さく示し、ほかの表示は使える', async () => {
    plan = () => json(500, { code: 'INTERNAL_ERROR', message: 'だめ' })
    await openCompared()
    plain()
    expect(recording().getByText('まとめて登録するスタブを用意できませんでした(INTERNAL_ERROR: だめ)。')).toHaveClass('hint')
    expect(candidateButton()).toHaveClass('primary')
  })
})

describe('記録の内容: この記録をまとめてスタブにする', () => {
  it('成功した記録では、押したときに初めて、その記録だけから作って出す', async () => {
    const user = await openDetail(12)
    expect(replays()).toEqual([])
    expect(recording().queryByRole('region', { name: 'まとめてスタブにする' })).toBeNull()
    plan = () => json(200, {
      stubs: [stub(6, GATEWAY, CHARGE, { name: 'A-1' }), stub(7, ORDERS, INSERT, { recommended: false, form: 'UNCONDITIONAL' })],
      unavailable: PLAN.unavailable.map(({ difference: _, ...u }) => u),
    })
    await user.click(makeButton()!)
    await recording().findByRole('region', { name: 'まとめてスタブにする' })
    expect(replays()).toEqual([{ base: '12' }])
    expect(region()).toHaveTextContent('同じリクエストをもう一度送っても、この記録と同じ結果にします。')
    expect(region()).not.toHaveTextContent('失敗')
    expect(region()).not.toHaveTextContent('結果は同じ') // 比べていないので、違いは書かない
    expect(inRegion().getByText('ほかのリクエストにも同じ結果を返すので、選んでいないもの(1件)')).toBeInTheDocument()
    // 比べていないので、作れなかったものは、すべて知らせる。
    expect(within(inRegion().getByRole('list', { name: '作れなかったもの' })).getAllByRole('listitem')).toHaveLength(2)
    await user.click(registerButton())
    await inRegion().findByText(/^1件のスタブを登録しました。/)
    expect(puts()).toEqual([MADE_ONE])
  })

  it('失敗した記録と、例外で終わった記録には、ボタンを出さない', async () => {
    const user = await openDetail(13)
    expect(makeButton()).toBeNull()
    exception = { type: 'a.b.Boom' }
    await user.click(recording().getByRole('button', { name: /^内容: #12 / }))
    await recording().findByText('a.b.Boom')
    expect(makeButton()).toBeNull()
  })

  it('待っている間に別の記録を開いたら、遅れて届いた応答は出さない。二重には送らない', async () => {
    server.ignoreAbort = true
    records = [FAILED, SUCCEEDED, record(11, 200)]
    const user = await openDetail(12)
    const g = deferred()
    server.gate['GET /replay'] = g.p
    pressTwice(makeButton()!)
    await recording().findByText('スクリプトを作っています…')
    expect(replays()).toHaveLength(1)
    await user.click(recording().getByRole('button', { name: /^内容: #11 / }))
    await settle()
    g.release()
    await settle()
    expect(makeButton()).toHaveAttribute('aria-disabled', 'false')
    expect(recording().queryByRole('region', { name: 'まとめてスタブにする' })).toBeNull()
  })

  it('別の記録を開くと、前の記録のものは残さない', async () => {
    records = [FAILED, SUCCEEDED, record(11, 200)]
    const user = await openDetail(12)
    await user.click(makeButton()!)
    await recording().findByRole('region', { name: 'まとめてスタブにする' })
    await user.click(recording().getByRole('button', { name: /^内容: #11 / }))
    await settle()
    expect(recording().queryByRole('region', { name: 'まとめてスタブにする' })).toBeNull()
  })

  it('取得に失敗したら理由を示し、作れるものがなければ、そのことを示す', async () => {
    plan = () => json(404, { code: 'RECORD_NOT_FOUND', message: '記録がありません' })
    const user = await openDetail(12)
    await user.click(makeButton()!)
    expect(await recording().findByRole('alert')).toHaveTextContent('記録がありません')
    plan = () => json(200, { stubs: [], unavailable: [] })
    await user.click(makeButton()!)
    expect(await recording().findByText('この記録から作れるスタブはありません。')).toBeInTheDocument()
    expect(recording().queryByRole('alert')).toBeNull()
    expect(recording().queryByRole('button', { name: /件のスタブを登録$/ })).toBeNull()
  })
})
