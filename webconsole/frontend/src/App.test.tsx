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
import { App } from './App'
import { reveal } from './reveal'

// スクロールの量は reveal.test.ts で確かめる。ここでは、呼ばれるかどうかだけを見る。
vi.mock('./reveal', () => ({ reveal: vi.fn() }))

const SS = 'cherry.sidedoor.demo.SampleService'
const M2 = 'toBeInvoked2(java.lang.Long,java.lang.Long)'
const FIND = 'findById(java.lang.Object)'
// 単純名が同じオーバーロードを持つクラス。サーバは shortMethod に正規の表記を入れる。
const DUP = 'cherry.sidedoor.demo.Overloaded'
const DUP_A = 'convert(a.Foo)'
const DUP_B = 'convert(b.Foo)'

interface Call { method: string; path: string; params: URLSearchParams; body?: any }
let calls: Call[]
let stubs: { className: string; method: string; script: string }[]
let classDown = false
let invokeHandler: (body: any) => Response | Promise<Response>

const json = (status: number, body: unknown) =>
  new Response(JSON.stringify(body), { status, headers: { 'Content-Type': 'application/json' } })

function installFetch() {
  vi.stubGlobal('fetch', vi.fn(async (url: string, init?: RequestInit) => {
    const u = new URL(url, 'http://x')
    const call: Call = {
      method: init?.method ?? 'GET',
      path: u.pathname.replace('/sidedoor/v1', ''),
      params: u.searchParams,
      body: init?.body ? JSON.parse(init.body as string) : undefined,
    }
    calls.push(call)
    const cn = u.searchParams.get('className')
    if (classDown && cn && /^(GET \/beans|GET \/methods)$/.test(`${call.method} ${call.path}`)) {
      return json(502, { code: 'BACKEND_UNAVAILABLE', message: 'down' })
    }
    switch (`${call.method} ${call.path}`) {
      case 'GET /beans':
        if (!cn) return json(200, { beans: [{ beanName: 'sampleService', className: SS }] })
        return cn === SS || cn === DUP
          ? json(200, { beans: [{ beanName: 'sampleService', className: cn }] })
          : json(404, { code: 'CLASS_NOT_FOUND', message: `not found: ${cn}` })
      case 'GET /methods':
        if (cn === DUP) {
          return json(200, { methods: [
            { method: DUP_A, shortMethod: DUP_A, returnType: 'void', declaringClass: DUP },
            { method: DUP_B, shortMethod: DUP_B, returnType: 'void', declaringClass: DUP },
          ] })
        }
        return cn === SS
          ? json(200, { methods: [
              { method: 'toBeInvoked0()', shortMethod: 'toBeInvoked0()', returnType: 'void', declaringClass: SS },
              { method: M2, shortMethod: 'toBeInvoked2(Long,Long)', returnType: 'java.lang.Long', declaringClass: SS },
              { method: FIND, shortMethod: 'findById(Object)', returnType: 'java.util.Optional', declaringClass: SS, actualMethod: 'findById(Long)' },
            ] })
          : json(404, { code: 'CLASS_NOT_FOUND', message: `not found: ${cn}` })
      case 'GET /stubs':
        return json(200, { stubs })
      case 'DELETE /stubs': {
        const n = stubs.length
        stubs = []
        return json(200, { removed: n })
      }
      case 'GET /stub': {
        const s = stubs.find((x) => x.className === cn && x.method === u.searchParams.get('method'))
        return s ? json(200, s) : json(404, { code: 'STUB_NOT_FOUND', message: 'none' })
      }
      case 'PUT /stub': {
        const s = { className: cn!, method: u.searchParams.get('method')!, script: call.body.script }
        stubs = [...stubs.filter((x) => x.method !== s.method), s]
        return json(200, s)
      }
      case 'DELETE /stub': {
        const before = stubs.length
        stubs = stubs.filter((x) => !(x.className === cn && x.method === u.searchParams.get('method')))
        return json(200, { removed: before - stubs.length })
      }
      case 'POST /invocations':
        return invokeHandler(call.body)
    }
    return json(404, { code: 'X', message: call.path })
  }))
}

const returned = (text: string) =>
  json(200, { outcome: 'RETURNED', className: SS, method: M2, type: 'java.lang.Long', value: 1, text })

beforeEach(() => {
  calls = []
  stubs = []
  classDown = false
  invokeHandler = () => returned('7')
  vi.mocked(reveal).mockClear()
  installFetch()
})
afterEach(() => vi.unstubAllGlobals())

async function selectTarget(user: ReturnType<typeof userEvent.setup>) {
  await user.type(screen.getByLabelText('クラス'), SS)
  await user.tab() // blur で確定
  await waitFor(() => expect(screen.getByRole('option', { name: /toBeInvoked2/ })).toBeInTheDocument())
  await user.selectOptions(screen.getByLabelText('メソッド'), M2)
}

describe('App', () => {
  it('対象が揃うまで実行できず、揃えば正規の method を送る(Bean は自動なら送らない)', async () => {
    const user = userEvent.setup()
    render(<App />)
    const run = screen.getByRole('button', { name: '実行' })
    expect(run).toHaveAttribute('aria-disabled', 'true')
    await selectTarget(user)
    expect(run).toBeEnabled()
    await user.click(run)
    const region = screen.getByRole('region', { name: '結果' })
    await within(region).findByText('7')
    const body = calls.find((c) => c.path === '/invocations')!.body
    expect(body).toEqual({ className: SS, method: M2 })
  })

  it('実際の型がある候補はそれを添えて表示し、ない候補は今までどおりに表示する', async () => {
    const user = userEvent.setup()
    render(<App />)
    await selectTarget(user)
    const withActual = screen.getByRole('option', { name: 'findById(Object) [実際の型: Long] → Optional' })
    expect(withActual).toHaveValue(FIND)
    const without = screen.getByRole('option', { name: 'toBeInvoked2(Long,Long) → Long' })
    expect(without).toHaveValue(M2)
    expect(without.textContent).not.toContain('実際の型')
  })

  it('実際の型がある候補を選んでも、正規の method を送る', async () => {
    const user = userEvent.setup()
    render(<App />)
    await selectTarget(user)
    await user.selectOptions(screen.getByLabelText('メソッド'), FIND)
    await user.click(screen.getByRole('button', { name: '実行' }))
    await within(screen.getByRole('region', { name: '結果' })).findByText('7')
    expect(calls.find((c) => c.path === '/invocations')!.body).toEqual({ className: SS, method: FIND })
  })

  it('Bean を選ぶと beanName を送り、結果は text を表示する', async () => {
    const user = userEvent.setup()
    invokeHandler = () => returned('9007199254740993')
    render(<App />)
    await selectTarget(user)
    await user.selectOptions(screen.getByLabelText('Bean'), 'sampleService')
    await user.click(screen.getByRole('button', { name: '実行' }))
    await within(screen.getByRole('region', { name: '結果' })).findByText('9007199254740993')
    expect(calls.find((c) => c.path === '/invocations')!.body.beanName).toBe('sampleService')
  })

  it('CLASS_NOT_FOUND を入力欄の近くに表示し、クラスを変えると選択を消す', async () => {
    const user = userEvent.setup()
    render(<App />)
    await selectTarget(user)
    const input = screen.getByLabelText('クラス')
    await user.clear(input)
    await user.type(input, 'no.Such')
    await user.tab()
    expect(await screen.findByText(/CLASS_NOT_FOUND/)).toBeInTheDocument()
    expect(screen.getByLabelText('メソッド')).toHaveValue('')
    expect(screen.getByRole('button', { name: '実行' })).toHaveAttribute('aria-disabled', 'true')
  })

  it('通信中は二重に送信せず、例外・エラーを区別して表示する', async () => {
    const user = userEvent.setup()
    let release!: () => void
    invokeHandler = () =>
      new Promise((resolve) => {
        release = () =>
          resolve(json(200, { outcome: 'THREW', className: SS, method: M2, exception: { type: 'java.lang.IllegalStateException', message: 'boom', stackTrace: ['a.B.c(B.java:1)'], cause: { type: 'java.io.IOException', message: 'disk' } } }))
      })
    render(<App />)
    await selectTarget(user)
    await user.click(screen.getByRole('button', { name: '実行' }))
    expect(screen.getByRole('button', { name: '実行' })).toHaveAttribute('aria-disabled', 'true')
    await user.keyboard('{Control>}{Enter}{/Control}')
    release()
    const region = screen.getByRole('region', { name: '結果' })
    await within(region).findByText('java.lang.IllegalStateException')
    expect(within(region).getByText('java.io.IOException')).toBeInTheDocument()
    expect(within(region).getByText(/スタックトレース/)).toBeInTheDocument()
    expect(calls.filter((c) => c.path === '/invocations')).toHaveLength(1)

    invokeHandler = () => json(422, { code: 'SCRIPT_ERROR', message: 'bad syntax' })
    await user.click(screen.getByRole('button', { name: '実行' }))
    await within(region).findByText('bad syntax')
    expect(within(region).getByText('SCRIPT_ERROR')).toBeInTheDocument()
  })

  it('行末の ; がなく、次の行が続きとして読まれるときは注意し、直すと消える。実行と登録は止めない', async () => {
    const user = userEvent.setup()
    render(<App />)
    await selectTarget(user)
    const notice = (panel: string) => document.querySelector(`#op-panel-${panel} [aria-live] .notice.warn`)

    // user-event では [ と { を重ねて打つ。
    await user.click(screen.getByRole('textbox', { name: '引数のスクリプト' }))
    await user.keyboard('const a = 1{Enter}[[a, 2]')
    await waitFor(() => expect(notice('invoke')).toHaveTextContent('2行目は「[」で始まるので、1行目の続きとして読まれます。別の文なら、1行目の文の終わりに「;」を付けてください。'))
    expect(notice('stub')).toBeNull()
    expect(screen.getByRole('button', { name: '実行' })).toHaveAttribute('aria-disabled', 'false')
    await user.keyboard('{ArrowUp}{End};')
    await waitFor(() => expect(notice('invoke')).toBeNull())

    await user.click(screen.getByRole('tab', { name: 'スタブ' }))
    await user.click(screen.getByRole('textbox', { name: '戻り値のスクリプト' }))
    await user.keyboard('const r = proceed(){Enter}({{a: r})')
    await waitFor(() => expect(notice('stub')).toHaveTextContent('2行目は「(」で始まるので、1行目の続きとして読まれます。'))
    await user.click(screen.getByRole('button', { name: '登録' }))
    expect(await screen.findByText('登録しました。')).toBeInTheDocument()
  })

  it('エラーのメッセージは改行を保って示し、同じ内容を例外のメッセージとして繰り返さない', async () => {
    const user = userEvent.setup()
    render(<App />)
    await selectTarget(user)
    const run = async (message: string, exception: object) => {
      invokeHandler = () => json(422, { code: 'X_ERROR', message, exception })
      await user.click(screen.getByRole('button', { name: '実行' }))
      const region = screen.getByRole('region', { name: '結果' })
      await waitFor(() => expect(region.querySelector('.failure-message')?.textContent).toBe(message))
      return region
    }

    // 構文の誤り。例外のほうは末尾に改行が付く。
    const syntax = "SyntaxError: script.js:1:3 Expected comma but found eof\n[1\n  ^"
    let region = await run(syntax, { type: 'org.x.PolyglotException', message: `${syntax}\n`, stackTrace: ['a.B.c(B.java:1)'] })
    expect(region.querySelector('.failure-message')).toHaveClass('mono')
    expect(region.querySelectorAll('.exception-message')).toHaveLength(0)
    expect(within(region).getByText('org.x.PolyglotException')).toBeInTheDocument()
    expect(within(region).getByText(/スタックトレース/)).toBeInTheDocument()

    // 説明を添えたメッセージ。原因の例外は別の内容なので残す。
    region = await run('4 番目の引数: 変換できません: Failed to convert', { type: 'a.Failed', message: 'Failed to convert', cause: { type: 'a.Format', message: 'Failed' } })
    expect(region.querySelector('.failure-message')).not.toHaveClass('mono')
    expect(Array.from(region.querySelectorAll('.exception-message')).map((e) => e.textContent)).toEqual(['Failed'])

    // 別の内容なら、どちらも示す。
    region = await run('呼び出せません', { type: 'a.Other', message: 'denied' })
    expect(Array.from(region.querySelectorAll('.exception-message')).map((e) => e.textContent)).toEqual(['denied'])
  })

  it('JSON でない応答と 401 を区別する', async () => {
    const user = userEvent.setup()
    render(<App />)
    await selectTarget(user)
    invokeHandler = () => new Response('<html>x</html>', { status: 200, headers: { 'Content-Type': 'text/html' } })
    await user.click(screen.getByRole('button', { name: '実行' }))
    const region = screen.getByRole('region', { name: '結果' })
    await within(region).findByText(/JSON ではない応答/)
    invokeHandler = () => new Response('', { status: 401 })
    await user.click(screen.getByRole('button', { name: '実行' }))
    await within(region).findByText(/認証が必要です/)
  })

  it('スタブ一覧から選ぶと対象とスクリプトに反映し、スタブのタブを開く', async () => {
    const user = userEvent.setup()
    stubs = [{ className: SS, method: M2, script: '9999' }]
    render(<App />)
    const list = screen.getByRole('region', { name: 'スタブ一覧' })
    await user.click(await within(list).findByRole("button", { name: /^toBeInvoked2/ }))
    // 候補の取得を待たずに method が確定している
    expect(screen.getByLabelText('メソッド')).toHaveValue(M2)
    expect(screen.getByLabelText('クラス')).toHaveValue(SS)
    expect(screen.getByRole('tab', { name: 'スタブ' })).toHaveAttribute('aria-selected', 'true')
    expect(screen.getByRole('textbox', { name: '戻り値のスクリプト' })).toHaveTextContent('9999')
    // 取得後も選択は保たれる
    await waitFor(() => expect(screen.getByRole('option', { name: /toBeInvoked2\(Long,Long\)/ })).toBeInTheDocument())
    expect(screen.getByLabelText('メソッド')).toHaveValue(M2)
  })

  it('登録・解除の結果を表示し、一覧を更新する。全解除は画面内で確認する', async () => {
    const user = userEvent.setup()
    render(<App />)
    await selectTarget(user)
    await user.click(screen.getByRole('tab', { name: 'スタブ' }))
    await user.click(within(screen.getByRole('tabpanel')).getByRole('textbox', { name: '戻り値のスクリプト' }))
    await user.keyboard('42')
    await waitFor(() => expect(screen.getByRole('button', { name: '登録' })).toHaveAttribute('aria-disabled', 'false'))
    await user.click(screen.getByRole('button', { name: '登録' }))
    expect(await screen.findByText('登録しました。')).toBeInTheDocument()
    const list = screen.getByRole('region', { name: 'スタブ一覧' })
    expect(await within(list).findByText('toBeInvoked2(Long,Long)')).toBeInTheDocument()

    await user.click(screen.getByRole('button', { name: '解除' }))
    expect(await screen.findByText('解除しました。')).toBeInTheDocument()
    await waitFor(() => expect(within(list).getByText('登録済みのスタブはありません。')).toBeInTheDocument())

    stubs = [{ className: SS, method: M2, script: '1' }]
    await user.click(within(list).getByRole('button', { name: '再読込み' }))
    await within(list).findByText('toBeInvoked2(Long,Long)') // 届くまでは「全解除」を押せない
    await user.click(within(list).getByRole('button', { name: '全解除' }))
    expect(stubs).toHaveLength(1) // 確認するまでは解除しない
    await user.click(within(list).getByRole('button', { name: 'すべて解除する' }))
    await waitFor(() => expect(stubs).toHaveLength(0))
  })

  it('登録済みの対象を選んでも、編集中のスクリプトを黙って上書きしない', async () => {
    const user = userEvent.setup()
    stubs = [{ className: SS, method: M2, script: '9999' }]
    render(<App />)
    await user.click(screen.getByRole('tab', { name: 'スタブ' }))
    await user.click(screen.getByRole('textbox', { name: '戻り値のスクリプト' }))
    await user.keyboard('1+1')
    await selectTarget(user)
    expect(await screen.findByText('エディタの内容と異なります。')).toBeInTheDocument()
    expect(screen.getByRole('textbox', { name: '戻り値のスクリプト' })).toHaveTextContent('1+1')
    await user.click(screen.getByRole('button', { name: 'エディタへ読み込む' }))
    expect(screen.getByRole('textbox', { name: '戻り値のスクリプト' })).toHaveTextContent('9999')
  })

  it('履歴に残り、選ぶと反映され、消去できる', async () => {
    const user = userEvent.setup()
    render(<App />)
    await selectTarget(user)
    await user.click(screen.getByRole('textbox', { name: '引数のスクリプト' }))
    await user.keyboard('[[1, 2]')
    await user.click(screen.getByRole('button', { name: '実行' }))
    const history = screen.getByRole('region', { name: '履歴' })
    await within(history).findByText('toBeInvoked2(Long,Long)')
    expect(JSON.parse(localStorage.getItem('sidedoor.history')!)).toHaveLength(1)
    await user.click(within(history).getByRole('button', { name: '履歴を消去' }))
    expect(within(history).getByText('呼出しの履歴はありません。')).toBeInTheDocument()
  })

  it('失敗した呼出しの履歴に印を付け、成功すると付けない', async () => {
    const user = userEvent.setup()
    // 印の項目がなかった頃の履歴と、知らない値。
    localStorage.setItem('sidedoor.history', JSON.stringify([
      { className: SS, method: M2, beanName: '', script: '"old"', at: 2 },
      { className: SS, method: M2, beanName: '', script: '"unknown"', at: 1, failure: 'X' },
    ]))
    render(<App />)
    await selectTarget(user)
    const history = screen.getByRole('region', { name: '履歴' })
    const marks = () => within(history).getAllByRole('listitem').map((r) => r.querySelector('.badge')?.textContent)
    const run = async (respond: () => Response) => {
      invokeHandler = respond
      await user.click(screen.getByRole('button', { name: '実行' }))
    }
    await user.click(screen.getByRole('textbox', { name: '引数のスクリプト' }))
    await user.keyboard('1')
    await run(() => json(422, { code: 'SCRIPT_ERROR', message: 'bad syntax' }))
    await waitFor(() => expect(marks()).toEqual(['エラー', undefined, undefined]))
    await run(() => json(200, { outcome: 'THREW', className: SS, method: M2, exception: { type: 'a.B', message: 'boom', stackTrace: [] } }))
    await waitFor(() => expect(marks()).toEqual(['例外', undefined, undefined]))
    expect(within(history).getByRole('button', { name: /^toBeInvoked2\(Long,Long\) ?例外/ })).toBeInTheDocument()
    await run(() => json(200, { outcome: 'RETURNED', className: SS, method: M2, type: 'java.lang.Long', text: '7' }))
    await screen.findByText('7')
    expect(marks()).toEqual([undefined, undefined, undefined])
  })

  it('履歴の行に引数を添えるので、同じメソッドの呼出しを見分けて選べる', async () => {
    const user = userEvent.setup()
    localStorage.setItem('sidedoor.history', JSON.stringify(['[5, 6]', '// 例\n[7,\n 8]', ''].map((script, i) => (
      { className: SS, method: M2, beanName: '', script, at: 3 - i }
    ))))
    render(<App />)
    const rows = within(screen.getByRole('region', { name: '履歴' })).getAllByRole('listitem')
    expect(rows.map((r) => r.querySelector('.item-arg')!.textContent)).toEqual(['[5, 6]', '[7, 8]', '(引数なし)'])
    // 選んで入るのは、省く前の元のスクリプト。
    await user.click(within(rows[1]!).getByRole('button', { name: /\[7, 8\]/ }))
    await waitFor(() => expect(screen.getByRole('textbox', { name: '引数のスクリプト' })).toHaveTextContent('// 例'))
  })

  it('履歴を選ぶと、クラス・Bean・メソッド・スクリプトに反映して呼出しのタブを開く', async () => {
    const user = userEvent.setup()
    localStorage.setItem('sidedoor.history', JSON.stringify([
      { className: SS, method: M2, beanName: 'sampleService', script: '[5, 6]', at: 1 },
    ]))
    render(<App />)
    await user.click(screen.getByRole('tab', { name: 'スタブ' }))
    await user.click(within(screen.getByRole('region', { name: '履歴' })).getByRole('button', { name: /^toBeInvoked2/ }))
    expect(screen.getByLabelText('クラス')).toHaveValue(SS)
    expect(screen.getByLabelText('メソッド')).toHaveValue(M2)
    expect(screen.getByLabelText('Bean')).toHaveValue('sampleService')
    expect(screen.getByRole('textbox', { name: '引数のスクリプト' })).toHaveTextContent('[5, 6]')
    expect(screen.getByRole('tab', { name: '呼出し' })).toHaveAttribute('aria-selected', 'true')
    await user.click(screen.getByRole('button', { name: '実行' }))
    await waitFor(() => expect(calls.find((c) => c.path === '/invocations')).toBeDefined())
    expect(calls.find((c) => c.path === '/invocations')!.body).toEqual({
      className: SS, method: M2, beanName: 'sampleService', script: '[5, 6]',
    })
  })

  describe('保存', () => {
    let saved: { name: string; text: Promise<string> } | undefined
    beforeEach(() => {
      saved = undefined
      let blob: Blob
      URL.createObjectURL = vi.fn((b: Blob) => { blob = b; return 'blob:x' })
      URL.revokeObjectURL = vi.fn()
      vi.spyOn(HTMLAnchorElement.prototype, 'click').mockImplementation(function (this: HTMLAnchorElement) {
        saved = { name: this.download, text: blob.text() }
      })
    })
    afterEach(() => vi.restoreAllMocks())

    it('呼出し: <shortMethod>.js に、Bean を選んでいれば // @bean: を付けて保存する', async () => {
      const user = userEvent.setup()
      render(<App />)
      await selectTarget(user)
      await user.selectOptions(screen.getByLabelText('Bean'), 'sampleService')
      await user.click(screen.getByRole('textbox', { name: '引数のスクリプト' }))
      await user.keyboard('[[1, 2]')
      await user.click(screen.getByRole('button', { name: '保存' }))
      expect(saved?.name).toBe('toBeInvoked2(Long,Long).js')
      expect(await saved!.text).toBe('// @bean: sampleService\n[1, 2]')
      // クラス名(置き場所のディレクトリ名)を案内している
      expect(within(screen.getByRole('tabpanel')).getByText(SS, { selector: '.save-row .mono' })).toBeInTheDocument()
    })

    it('実際の型がある候補でも、ファイル名は shortMethod にする', async () => {
      const user = userEvent.setup()
      render(<App />)
      await selectTarget(user)
      await user.selectOptions(screen.getByLabelText('メソッド'), FIND)
      await user.click(screen.getByRole('textbox', { name: '引数のスクリプト' }))
      await user.keyboard('[[1]')
      await user.click(screen.getByRole('button', { name: '保存' }))
      expect(saved?.name).toBe('findById(Object).js')
    })

    it('単純名が同じオーバーロードでは、案内も保存も正規の表記のファイル名にする', async () => {
      const user = userEvent.setup()
      render(<App />)
      await user.type(screen.getByLabelText('クラス'), DUP)
      await user.tab()
      await waitFor(() => expect(screen.getByRole('option', { name: /convert\(b\.Foo\)/ })).toBeInTheDocument())
      await user.selectOptions(screen.getByLabelText('メソッド'), DUP_B)
      await user.click(screen.getByRole('button', { name: '保存' }))
      expect(saved?.name).toBe('convert(b.Foo).js')
      expect(within(screen.getByRole('tabpanel')).getByText('convert(b.Foo).js', { selector: '.save-row .mono' }))
        .toBeInTheDocument()
    })

    it('スタブ: Bean の指定は付けず、戻り値のスクリプトをそのまま保存する', async () => {
      const user = userEvent.setup()
      render(<App />)
      await selectTarget(user)
      await user.selectOptions(screen.getByLabelText('Bean'), 'sampleService')
      await user.click(screen.getByRole('tab', { name: 'スタブ' }))
      await user.click(screen.getByRole('textbox', { name: '戻り値のスクリプト' }))
      await user.keyboard('9999')
      await user.click(within(screen.getByRole('tabpanel')).getByRole('button', { name: '保存' }))
      expect(saved?.name).toBe('toBeInvoked2(Long,Long).js')
      expect(await saved!.text).toBe('9999')
    })
  })

  it('タブは矢印キーで切り替えられる', async () => {
    const user = userEvent.setup()
    render(<App />)
    screen.getByRole('tab', { name: '呼出し' }).focus()
    await user.keyboard('{ArrowRight}')
    expect(screen.getByRole('tab', { name: 'スタブ' })).toHaveAttribute('aria-selected', 'true')
    expect(screen.getByRole('tab', { name: 'スタブ' })).toHaveFocus()
  })
})

describe('App: 画面の構成', () => {
  const settle = () => act(async () => { await new Promise((r) => setTimeout(r, 25)) })
  const follows = (a: Element, b: Element) => !!(a.compareDocumentPosition(b) & Node.DOCUMENT_POSITION_FOLLOWING)

  it('「呼出し」のタブでは、結果が「実行」のすぐ下にあり、保存はその下にある', async () => {
    render(<App />)
    await settle()
    const run = screen.getByRole('button', { name: '実行' })
    const result = screen.getByRole('region', { name: '結果' })
    const save = screen.getByRole('button', { name: '保存' })
    expect(follows(run, result)).toBe(true)
    expect(follows(result, save)).toBe(true)
  })

  it('「スタブ」のタブの並びは、これまでどおり(登録の操作、結果の文言、保存の順)', async () => {
    const user = userEvent.setup()
    render(<App />)
    await user.click(screen.getByRole('tab', { name: 'スタブ' }))
    await settle()
    const panel = document.getElementById('op-panel-stub')!
    const register = within(panel).getByRole('button', { name: '登録' })
    const save = within(panel).getByRole('button', { name: '保存' })
    expect(follows(register, save)).toBe(true)
  })

  it('タブが対象の欄より上にある', async () => {
    render(<App />)
    await settle()
    expect(follows(screen.getByRole('tablist'), screen.getByRole('region', { name: '対象' }))).toBe(true)
  })

  it('「記録」のタブでは対象の欄が見えず、戻ると入力した内容・選択が残っている', async () => {
    const user = userEvent.setup()
    render(<App />)
    await selectTarget(user)
    const tabs = screen.getByRole('tablist')
    const top = tabs.getBoundingClientRect().top
    expect(screen.getByLabelText('クラス')).toBeVisible()

    await user.click(screen.getByRole('tab', { name: '記録' }))
    expect(screen.getByLabelText('クラス')).not.toBeVisible()
    expect(screen.queryByRole('textbox', { name: 'クラス' })).not.toBeInTheDocument()
    expect(screen.getByRole('tablist')).toBe(tabs) // タブは作り直されない
    expect(tabs.getBoundingClientRect().top).toBe(top)

    await user.click(screen.getByRole('tab', { name: '呼出し' }))
    expect(screen.getByLabelText('クラス')).toBeVisible()
    expect(screen.getByLabelText('クラス')).toHaveValue(SS)
    expect(screen.getByLabelText('メソッド')).toHaveValue(M2)
    expect(screen.getByRole('button', { name: '実行' })).toBeEnabled()
  })

  it('「スタブ」のタブでは対象の欄が見える', async () => {
    const user = userEvent.setup()
    render(<App />)
    await user.click(screen.getByRole('tab', { name: 'スタブ' }))
    await settle()
    expect(screen.getByLabelText('クラス')).toBeVisible()
  })
})

describe('App: 結果を見える位置へ寄せる', () => {
  // 結果の文字が出てから effect が動くまでには間がある。動いたあとに、余分に動かないことまで見る。
  const settle = () => act(async () => { await new Promise((r) => setTimeout(r, 25)) })
  const revealedOnce = async () => {
    await waitFor(() => expect(reveal).toHaveBeenCalled())
    await settle()
    expect(reveal).toHaveBeenCalledTimes(1)
  }

  it('呼出しの結果が出たときに、結果の欄を対象にして1回だけ動く', async () => {
    const user = userEvent.setup()
    render(<App />)
    await selectTarget(user)
    expect(reveal).not.toHaveBeenCalled()
    await user.click(screen.getByRole('button', { name: '実行' }))
    await within(screen.getByRole('region', { name: '結果' })).findByText('7')
    await revealedOnce()
    const el = vi.mocked(reveal).mock.calls[0]![0] as HTMLElement
    expect(el).toContainElement(screen.getByRole('region', { name: '結果' }))
  })

  it('呼出しが失敗したときにも動く', async () => {
    invokeHandler = () => json(422, { code: 'SCRIPT_ERROR', message: 'bad syntax' })
    const user = userEvent.setup()
    render(<App />)
    await selectTarget(user)
    await user.click(screen.getByRole('button', { name: '実行' }))
    await within(screen.getByRole('region', { name: '結果' })).findByText('bad syntax')
    await revealedOnce()
  })

  it('結果が出る前(実行中)や、タブを移って戻っただけでは動かない', async () => {
    let release!: () => void
    invokeHandler = () => new Promise((resolve) => { release = () => resolve(returned('7')) })
    const user = userEvent.setup()
    render(<App />)
    await selectTarget(user)
    await user.click(screen.getByRole('button', { name: '実行' }))
    expect(reveal).not.toHaveBeenCalled()
    release()
    await within(screen.getByRole('region', { name: '結果' })).findByText('7')
    await revealedOnce()
    await user.click(screen.getByRole('tab', { name: 'スタブ' }))
    await user.click(screen.getByRole('tab', { name: '呼出し' }))
    await settle()
    expect(reveal).toHaveBeenCalledTimes(1)
  })

  it('応答を待つ間に別のタブへ移っていたら動かさない', async () => {
    let release!: () => void
    invokeHandler = () => new Promise((resolve) => { release = () => resolve(returned('7')) })
    const user = userEvent.setup()
    render(<App />)
    await selectTarget(user)
    await user.click(screen.getByRole('button', { name: '実行' }))
    await user.click(screen.getByRole('tab', { name: 'スタブ' }))
    release()
    await waitFor(() => expect(within(screen.getByRole('region', { name: '結果', hidden: true })).getByText('7')).toBeInTheDocument())
    await settle()
    expect(reveal).not.toHaveBeenCalled()
  })
})

describe('クラス欄の入力による自動の確定', () => {
  beforeEach(() => {
    vi.useFakeTimers({ toFake: ['setTimeout', 'clearTimeout'] })
  })
  afterEach(() => vi.useRealTimers())

  // userEvent は実の setTimeout を待つので、偽物の間は fireEvent で操作する。
  const flush = () =>
    act(async () => {
      for (let i = 0; i < 3; i++) await new Promise((r) => setImmediate(r))
    })
  const tick = (ms: number) =>
    act(async () => {
      await vi.advanceTimersByTimeAsync(ms)
      for (let i = 0; i < 3; i++) await new Promise((r) => setImmediate(r))
    })
  const input = () => screen.getByLabelText('クラス')
  // 打鍵と同じ inputType の input イベントを送る(inputType なしは、候補の選択として即座に確定する)。
  const typeClass = (v: string) => {
    const el = input() as HTMLInputElement
    Object.getOwnPropertyDescriptor(HTMLInputElement.prototype, 'value')!.set!.call(el, v)
    fireEvent(el, new InputEvent('input', { bubbles: true, inputType: 'insertText' }))
  }
  const classCalls = () => calls.filter((c) => c.params.get('className') && /^\/(beans|methods)$/.test(c.path))
  const status = () => document.getElementById('class-status')!
  const runButton = () => screen.getByRole('button', { name: '実行' })

  async function committedSs() {
    render(<App />)
    await flush()
    typeClass(SS)
    await tick(400)
    fireEvent.change(screen.getByLabelText('メソッド'), { target: { value: M2 } })
  }

  it('Enter も blur もなしで、打ち終えて400ms後にメソッドを選べ、実行できる。要求は二重に出ない', async () => {
    render(<App />)
    await flush()
    typeClass(SS)
    await tick(399)
    expect(classCalls()).toHaveLength(0)
    await tick(1)
    expect(calls.filter((c) => c.path === '/beans' && c.params.get('className') === SS)).toHaveLength(1)
    expect(calls.filter((c) => c.path === '/methods')).toHaveLength(1)
    fireEvent.change(screen.getByLabelText('メソッド'), { target: { value: M2 } })
    expect(runButton()).toBeEnabled()
    fireEvent.click(runButton())
    await flush()
    expect(calls.find((c) => c.path === '/invocations')!.body).toEqual({ className: SS, method: M2 })
    expect(classCalls()).toHaveLength(2)
  })

  it('途中の名前では確定せず、前のクラスの選択が残り、赤いエラーは出ない。入力を続けると消える', async () => {
    await committedSs()
    typeClass(`${SS.slice(0, -1)}`)
    await tick(400)
    expect(status()).toHaveTextContent('このクラスは見つかりません。')
    expect(status().querySelector('.error-text')).toBeNull()
    expect(input()).not.toHaveAttribute('aria-invalid')
    expect(screen.getByLabelText('メソッド')).toHaveValue(M2)
    expect(screen.getByRole('option', { name: /toBeInvoked2/ })).toBeInTheDocument()
    expect(runButton()).toHaveAttribute('aria-disabled', 'true')
    typeClass(`${SS.slice(0, -2)}`)
    expect(status()).not.toHaveTextContent('見つかりません')
  })

  it('確定したクラスのエラーは、打ち直すと消え、新しい入力の案内を隠さない', async () => {
    render(<App />)
    await flush()
    typeClass('no.Such')
    fireEvent.keyDown(input(), { key: 'Enter' })
    await flush()
    expect(status()).toHaveTextContent('CLASS_NOT_FOUND')
    expect(input()).toHaveAttribute('aria-invalid', 'true')
    typeClass('no.SuchX')
    expect(status()).not.toHaveTextContent('CLASS_NOT_FOUND')
    expect(input()).not.toHaveAttribute('aria-invalid')
    await tick(400)
    expect(status()).toHaveTextContent('このクラスは見つかりません。')
  })

  it('入力を確定済みのクラスに戻すと、選んであったメソッドのまま実行できる', async () => {
    await committedSs()
    typeClass(`${SS}X`)
    await tick(400)
    expect(status()).toHaveTextContent('見つかりません')
    const n = classCalls().length
    typeClass(SS)
    expect(status()).not.toHaveTextContent('見つかりません')
    await tick(1000)
    expect(classCalls()).toHaveLength(n)
    expect(screen.getByLabelText('メソッド')).toHaveValue(M2)
    expect(runButton()).toBeEnabled()
  })

  it('末尾が . の途中の入力・空・クラス名の形でない入力では、要求を送らない', async () => {
    render(<App />)
    await flush()
    for (const v of ['cherry.', 'cherry..Foo', '1abc', 'a b', '   ', '']) {
      typeClass(v)
      await tick(1000)
    }
    expect(classCalls()).toHaveLength(0)
    // $・_・数字・Unicode の識別子は対象になる
    typeClass('a_b.$C1.日本語')
    await tick(400)
    expect(classCalls().length).toBeGreaterThan(0)
  })

  it('案内は、入力の途中では最後まで入力するよう促し、欄が空ならクラスとメソッドの選択を促す', async () => {
    await committedSs()
    typeClass(`${SS}X`)
    expect(screen.getByText('クラス名を最後まで入力すると操作できます。')).toBeInTheDocument()
    typeClass('')
    expect(screen.getByText('クラスとメソッドを選ぶと実行できます。')).toBeInTheDocument()
  })

  it('502 のときは確定し、赤いエラーを出して、「再取得」で取り直せる', async () => {
    render(<App />)
    await flush()
    classDown = true
    typeClass(SS)
    await tick(400)
    expect(status()).toHaveTextContent(/BACKEND_UNAVAILABLE/)
    expect(screen.getByRole('button', { name: '再取得' })).toBeInTheDocument()
    classDown = false
    fireEvent.click(screen.getByRole('button', { name: '再取得' }))
    await flush()
    expect(screen.getByRole('option', { name: /toBeInvoked2/ })).toBeInTheDocument()
    expect(screen.queryByRole('button', { name: '再取得' })).toBeNull()
  })

  it('アンマウント後は、待ちのタイマーが要求を送らない', async () => {
    const { unmount } = render(<App />)
    await flush()
    typeClass(SS)
    await tick(200)
    unmount()
    await tick(1000)
    expect(classCalls()).toHaveLength(0)
  })

  it('Enter で確定すると、待ちのタイマーは取り消され、要求は1回だけ', async () => {
    render(<App />)
    await flush()
    typeClass(SS)
    fireEvent.keyDown(input(), { key: 'Enter' })
    await tick(1000)
    expect(calls.filter((c) => c.path === '/methods')).toHaveLength(1)
  })
})
