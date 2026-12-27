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

import { fireEvent, render, screen, within } from '@testing-library/react'
import { App } from './App'
import { type FakeServer, backendDown, installFakeServer } from './testing/fakeServer'
import { deferred, flush, json, list, panel, resetVisibility, tick, useTimers } from './testing/helpers'

// 対象アプリの再起動で消えたスタブを、登録し直せること。接続先の表示。
const SS = 'app.Svc'
const A = 'a()'
const B = 'b()'
const C = 'c()'

let server: FakeServer
let putFailsAt: string | null

beforeEach(() => {
  putFailsAt = null
  useTimers()
  server = installFakeServer()
  const put = server.handlers['PUT /stub']!
  server.handlers['PUT /stub'] = (c) => (c.params.get('method') === putFailsAt ? json(400, { code: 'INVALID_REQUEST', message: 'だめ' }) : put(c))
})
afterEach(() => {
  vi.useRealTimers()
  vi.unstubAllGlobals()
  resetVisibility()
})

const open = async () => {
  render(<App />)
  await flush()
}
const group = () => screen.queryByRole('group', { name: '失われたスタブ' })
const lostText = (n: number) => `対象アプリが起動し直したので、${n}件のスタブが失われました。`
const status = () => screen.getAllByRole('status').map((e) => e.textContent).join('|')
const restore = (n: number) => fireEvent.click(screen.getByRole('button', { name: `${n}件を登録し直す` }))
const stubs = (...ms: string[]) => ms.map((m) => ({ className: SS, method: m, script: m === A ? '1' : '2' }))

describe('再起動で失われたスタブ', () => {
  it('起動の時刻が変わったとき、直前の一覧にあって新しい一覧にないものを、一覧の中で知らせる', async () => {
    server.stubs = stubs(A, B)
    await open()
    expect(group()).toBeNull()
    server.restart()
    await tick(5000)
    const g = within(group()!)
    expect(g.getByText(lostText(2))).toBeInTheDocument()
    expect(group()!.closest('section')).toBe(list())
    expect(g.getByRole('button', { name: '2件を登録し直す' })).toHaveClass('primary')
    expect(g.getByRole('button', { name: '閉じる' })).toBeInTheDocument()
    expect(g.getByText(`${SS}#${A}`)).toBeInTheDocument()
    expect(g.getByText(`${SS}#${B}`)).toBeInTheDocument()
    expect(group()!.querySelector('details')).not.toHaveAttribute('open')
  })

  it('名前のあるスタブは クラス#メソッド@名前 で示す', async () => {
    server.stubs = [{ className: SS, method: A, name: 'x', script: '1' }]
    await open()
    server.restart()
    await tick(5000)
    expect(within(group()!).getByText(`${SS}#${A}@x`)).toBeInTheDocument()
  })

  it('起動の時刻が同じまま減ったとき(ほかで解除したとき)は知らせない', async () => {
    server.stubs = stubs(A, B)
    await open()
    server.stubs = stubs(A)
    await tick(5000)
    expect(within(list()).queryByText(`${SS}#${B}`)).not.toBeInTheDocument()
    expect(group()).toBeNull()
  })

  it('画面を開いて最初の取得では、(何も登録されていなくても)知らせない', async () => {
    server.restart()
    server.stubs = stubs(A)
    await open()
    expect(group()).toBeNull()
  })

  it('取得に失敗している間も前の一覧を覚えていて、起動し終わったときに知らせる', async () => {
    server.stubs = stubs(A, B)
    await open()
    server.down = true
    await tick(5000)
    await tick(5000)
    expect(group()).toBeNull()
    server.restart()
    server.down = false
    await tick(5000)
    expect(screen.getByText(lostText(2))).toBeInTheDocument()
  })

  it('同じ内容で残っている(起動時に登録される)スタブは含めない。スクリプトが違えば含める', async () => {
    server.stubs = stubs(A, B, C)
    await open()
    server.restart()
    server.stubs = [...stubs(A), { className: SS, method: B, script: '別' }]
    await tick(5000)
    expect(screen.getByText(lostText(2))).toBeInTheDocument()
    const g = within(group()!)
    expect(g.queryByText(`${SS}#${A}`)).not.toBeInTheDocument()
    expect(g.getByText(`${SS}#${B}`)).toBeInTheDocument()
    expect(g.getByText(`${SS}#${C}`)).toBeInTheDocument()
  })

  it('失われたものがなければ、再起動しても知らせない', async () => {
    await open()
    server.restart()
    await tick(5000)
    expect(group()).toBeNull()
  })

  it('登録し直すと、注意を消し、操作の結果の所に知らせる。登録は順に、元のスクリプトで行う', async () => {
    server.stubs = stubs(A, B)
    await open()
    server.restart()
    await tick(5000)
    restore(2)
    await flush()
    expect(group()).toBeNull()
    expect(status()).toContain('2件のスタブを登録し直しました。')
    expect(status()).not.toContain('同じリクエスト')
    expect(server.stubs.map((s) => `${s.method}=${s.script}`)).toEqual([`${A}=1`, `${B}=2`])
    expect(server.keys().filter((k) => k === 'PUT /stub')).toHaveLength(2)
    // 注意はそのまま戻ってこない(取り直しても、起動の時刻は同じ)。
    await tick(5000)
    expect(group()).toBeNull()
  })

  it('登録し直したものに効かない見込みのものがあれば、件数と一覧で確かめることを添えて、注意にする', async () => {
    server.stubs = stubs(A, B)
    await open()
    server.restart()
    await tick(5000)
    const put = server.handlers['PUT /stub']!
    server.handlers['PUT /stub'] = async (c) => {
      const r = await put(c)
      return c.params.get('method') === A ? json(200, { ...(await r.json()), ineffective: 'final です' }) : r
    }
    restore(2)
    await flush()
    const text = '2件のスタブを登録し直しました。うち1件は、効かない見込みです。スタブ一覧で理由を確かめてください。'
    expect(screen.getByText(text)).toHaveClass('notice', 'warn')
    expect(status()).not.toContain('final です')
  })

  it('途中で失敗したら、注意を残し、まだ登録できていないものだけを次の対象にする', async () => {
    server.stubs = stubs(A, B, C)
    await open()
    server.restart()
    await tick(5000)
    putFailsAt = B
    restore(3)
    await flush()
    expect(status()).toContain('1件を登録しました。2件目の')
    expect(status()).toContain('を登録できませんでした。')
    expect(screen.getByText(lostText(2))).toBeInTheDocument()
    const g = within(group()!)
    expect(g.queryByText(`${SS}#${A}`)).not.toBeInTheDocument()
    putFailsAt = null
    const before = server.count('PUT /stub')
    restore(2)
    await flush()
    expect(server.count('PUT /stub') - before).toBe(2)
    expect(group()).toBeNull()
    expect(server.stubs.map((s) => s.method)).toEqual([A, B, C])
  })

  it('登録している間は二度押しできない', async () => {
    server.stubs = stubs(A, B)
    await open()
    server.restart()
    await tick(5000)
    const g = deferred()
    server.gate[`PUT /stub ${A}`] = g.p
    restore(2)
    await flush()
    const button = screen.getByRole('button', { name: '2件を登録し直す' })
    expect(button).toHaveAttribute('aria-disabled', 'true')
    expect(screen.getByRole('button', { name: '閉じる' })).toHaveAttribute('aria-disabled', 'true')
    fireEvent.click(button)
    await flush()
    g.release()
    await flush()
    expect(server.count('PUT /stub')).toBe(2)
  })

  it('閉じるで注意を消す。同じ起動の間は戻らない', async () => {
    server.stubs = stubs(A)
    await open()
    server.restart()
    await tick(5000)
    fireEvent.click(screen.getByRole('button', { name: '閉じる' }))
    expect(group()).toBeNull()
    await tick(5000)
    expect(group()).toBeNull()
    expect(server.count('PUT /stub')).toBe(0)
  })

  it('全解除で注意も消す', async () => {
    server.stubs = stubs(A)
    await open()
    server.restart()
    server.stubs = stubs(B)
    await tick(5000)
    expect(group()).not.toBeNull()
    fireEvent.click(screen.getByRole('button', { name: '全解除' }))
    fireEvent.click(screen.getByRole('button', { name: 'すべて解除する' }))
    await flush()
    expect(group()).toBeNull()
  })

  it('続けて再起動したら、前に失われたものも合わせて持ち続ける。同じものは1つにする', async () => {
    server.stubs = stubs(A, B)
    await open()
    server.restart()
    await tick(5000)
    expect(screen.getByText(lostText(2))).toBeInTheDocument()
    // 登録し直す前に、C を登録してからもう一度再起動した。
    server.stubs = stubs(C)
    await tick(5000)
    server.restart()
    await tick(5000)
    expect(screen.getByText(lostText(3))).toBeInTheDocument()
    server.restart()
    await tick(5000)
    expect(screen.getByText(lostText(3))).toBeInTheDocument()
    expect(within(group()!).getAllByText(`${SS}#${A}`)).toHaveLength(1)
  })

  it('再起動の後に、利用者が同じスタブを登録したら、失われたものから除く', async () => {
    server.stubs = stubs(A, B)
    await open()
    fireEvent.click(within(list()).getByRole('button', { name: /^a\(\)/ }))
    await flush()
    server.restart()
    await tick(5000)
    expect(screen.getByText(lostText(2))).toBeInTheDocument()
    fireEvent.click(within(panel()).getByRole('button', { name: '登録' }))
    await flush()
    expect(screen.getByText(lostText(1))).toBeInTheDocument()
    expect(within(group()!).queryByText(`${SS}#${A}`)).not.toBeInTheDocument()
    expect(within(group()!).getByText(`${SS}#${B}`)).toBeInTheDocument()
  })

  it('再起動で登録済みのスタブがなくなっても、「ほかで登録内容が変わりました」とは知らせない', async () => {
    server.stubs = stubs(A)
    await open()
    fireEvent.click(within(list()).getByRole('button', { name: new RegExp(`^a\\(\\)`) }))
    await flush()
    server.restart()
    await tick(5000)
    expect(group()).not.toBeNull()
    expect(panel()).not.toHaveTextContent('ほかで登録内容が変わりました')
    expect(document.body).not.toHaveTextContent('ほかで登録内容が変わりました')
  })
})

describe('接続先', () => {
  it('見出しの説明の所に接続先を示し、題名の先頭をホストとポートにする', async () => {
    server.handlers['GET /console/target'] = () => json(200, { url: 'http://localhost:8080/demo' })
    await open()
    expect(screen.getByText('接続先: http://localhost:8080/demo')).toBeInTheDocument()
    expect(document.title).toBe('localhost:8080/demo - sidedoor')
    expect(server.keys().filter((k) => k === 'GET /console/target')).toHaveLength(1)
    await tick(5000)
    expect(server.count('GET /console/target')).toBe(1)
  })

  it('パスがなければ、ホストとポートだけ', async () => {
    await open()
    expect(screen.getByText('接続先: http://localhost:8080')).toBeInTheDocument()
    expect(document.title).toBe('localhost:8080 - sidedoor')
  })

  it('取得に失敗したら、何も示さず題名も変えない。ほかの機能は使える', async () => {
    document.title = 'もとの題名'
    server.handlers['GET /console/target'] = () => backendDown()
    server.stubs = stubs(A)
    await open()
    expect(screen.queryByText(/接続先/)).not.toBeInTheDocument()
    expect(document.title).toBe('もとの題名')
    expect(within(list()).getByText(`a()`)).toBeInTheDocument()
  })
})

describe('core と Web コンソールの版', () => {
  const notice = () => screen.queryByText(/同じ版にそろえてください/)
  const serve = (core?: string, console?: string) => {
    server.coreVersion = core
    server.handlers['GET /console/target'] = () => json(200, { url: 'http://localhost:8080', ...(console ? { version: console } : {}) })
  }

  it('Web コンソールの版を、接続先の並びに示す。同じ版なら注意は出さない', async () => {
    serve('0.0.1', '0.0.1')
    await open()
    expect(screen.getByText('接続先: http://localhost:8080')).toBeInTheDocument()
    expect(screen.getByText('版: 0.0.1')).toBeInTheDocument()
    expect(notice()).toBeNull()
  })

  it('版が違えば、見出しの下に注意を出す', async () => {
    serve('0.0.0', '0.0.1')
    await open()
    const n = screen.getByText('対象アプリの core は 0.0.0、この Web コンソールは 0.0.1 です。同じ版にそろえてください。')
    expect(n).toHaveClass('notice', 'warn')
    expect(n.previousElementSibling).toBe(screen.getByRole('banner'))
  })

  it('core の版が分からなければ、何も言わない', async () => {
    serve(undefined, '0.0.1')
    await open()
    expect(screen.getByText('版: 0.0.1')).toBeInTheDocument()
    expect(notice()).toBeNull()
  })

  it('Web コンソールの版が分からなければ、版を示さず、何も言わない', async () => {
    serve('0.0.0')
    await open()
    expect(screen.getByText('接続先: http://localhost:8080')).toBeInTheDocument()
    expect(screen.queryByText(/版:/)).toBeNull()
    expect(notice()).toBeNull()
  })

  it('対象アプリを入れ替えて版が変われば、次の取得で注意が出たり消えたりする', async () => {
    serve('0.0.1', '0.0.1')
    await open()
    expect(notice()).toBeNull()
    server.coreVersion = '0.0.0'
    await tick(5000)
    expect(screen.getByText('対象アプリの core は 0.0.0、この Web コンソールは 0.0.1 です。同じ版にそろえてください。')).toBeInTheDocument()
    server.coreVersion = '0.0.1'
    await tick(5000)
    expect(notice()).toBeNull()
  })

  it('入れ替えた対象アプリの core の版が分からなくなれば、前の版のまま注意を出し続けない', async () => {
    serve('0.0.0', '0.0.1')
    await open()
    expect(notice()).toBeInTheDocument()
    server.coreVersion = undefined
    await tick(5000)
    expect(notice()).toBeNull()
  })
})
