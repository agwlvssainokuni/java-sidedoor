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

import { cleanup, fireEvent, render, screen, waitFor } from '@testing-library/react'
import type { Failure, StubInfo } from '../types'
import { StubList } from './StubList'

const stub = (runs?: number, replaced?: number): StubInfo => ({
  className: 'app.Svc',
  method: 'a()',
  script: '1',
  ...(runs === undefined ? {} : { runs }),
  ...(replaced === undefined ? {} : { replaced }),
})

function show(s: StubInfo): string {
  render(
    <StubList
      stubs={[s]}
      loaded
      failure={null}
      busy={false}
      onSelect={() => {}}
      onRemove={() => {}}
      onClear={() => {}}
      onReload={() => {}}
    />,
  )
  return screen.getByRole('listitem').textContent ?? ''
}

describe('StubList の動いた回数', () => {
  it.each([
    ['まだ動いていない', stub(0, 0), 'まだ動いていません'],
    ['差し替えた回数が分からない', stub(3), '3回動きました'],
    ['すべて差し替えた', stub(2, 2), '2回動き、結果を差し替えました'],
    ['1つも差し替えていない', stub(2, 0), '2回動きましたが、結果は差し替えていません'],
    ['一部を差し替えた', stub(5, 2), '5回動き、うち2回は結果を差し替えました'],
  ])('%s', (_name, s, text) => {
    expect(show(s)).toContain(text)
  })

  it('回数が分からない古い対象アプリでは何も出さない', () => {
    expect(show(stub())).not.toMatch(/動/)
  })
})

describe('StubList のまとめて保存', () => {
  let saved: { name: string; blob: Blob } | undefined

  beforeEach(() => {
    saved = undefined
    let blob: Blob
    URL.createObjectURL = vi.fn((b: Blob) => {
      blob = b
      return 'blob:x'
    })
    URL.revokeObjectURL = vi.fn()
    vi.spyOn(HTMLAnchorElement.prototype, 'click').mockImplementation(function (this: HTMLAnchorElement) {
      saved = { name: this.download, blob }
    })
  })

  afterEach(() => {
    vi.restoreAllMocks()
    vi.unstubAllGlobals()
    vi.useRealTimers()
  })

  function respond(status: number, body: BodyInit, contentType: string) {
    vi.stubGlobal('fetch', vi.fn(async () => new Response(body, { status, headers: { 'Content-Type': contentType } })))
  }

  function list(stubs: StubInfo[], failure: Failure | null = null, loaded = true) {
    render(
      <StubList
        stubs={stubs}
        loaded={loaded}
        failure={failure}
        busy={false}
        onSelect={() => {}}
        onRemove={() => {}}
        onClear={() => {}}
        onReload={() => {}}
      />,
    )
  }

  it('GET /stub-archive の本文を、現地時刻の名前で保存する', async () => {
    vi.useFakeTimers({ toFake: ['Date'] })
    vi.setSystemTime(new Date(2026, 0, 2, 3, 4, 5))
    const bytes = new Uint8Array([0x50, 0x4b, 3, 4, 0, 255])
    respond(200, bytes, 'application/zip')
    list([stub()])
    expect(screen.getByText(/CLI の/).textContent).toContain('stub put')

    fireEvent.click(screen.getByRole('button', { name: 'まとめて保存' }))

    await waitFor(() => expect(saved).toBeDefined())
    expect(saved!.name).toBe('sidedoor-stubs-20260102-030405.zip')
    expect(new Uint8Array(await saved!.blob.arrayBuffer())).toEqual(bytes)
    const [url, init] = vi.mocked(fetch).mock.calls[0]!
    expect(url).toBe('/sidedoor/v1/stub-archive')
    expect((init as RequestInit).method).toBe('GET')
  })

  it('取っている間は押せない', async () => {
    let finish: (r: Response) => void = () => {}
    vi.stubGlobal('fetch', vi.fn(() => new Promise<Response>((resolve) => (finish = resolve))))
    list([stub()])

    fireEvent.click(screen.getByRole('button', { name: 'まとめて保存' }))

    await waitFor(() => expect(screen.getByRole('button', { name: 'まとめて保存' })).toHaveAttribute('aria-disabled', 'true'))
    fireEvent.click(screen.getByRole('button', { name: 'まとめて保存' }))
    expect(fetch).toHaveBeenCalledTimes(1)
    finish(new Response(new Uint8Array([1]), { status: 200, headers: { 'Content-Type': 'application/zip' } }))
    await waitFor(() => expect(screen.getByRole('button', { name: 'まとめて保存' })).toHaveAttribute('aria-disabled', 'false'))
  })

  it('スタブが1件もないときと、一覧を取れていないときは出さない', () => {
    list([])
    expect(screen.queryByRole('button', { name: 'まとめて保存' })).toBeNull()
    cleanup()
    list([stub()], { type: 'network', message: 'x' })
    expect(screen.queryByRole('button', { name: 'まとめて保存' })).toBeNull()
    expect(screen.queryByText(/stub put/)).toBeNull()
  })

  it('失敗は近くに示し、もう一度押せば取り直せる', async () => {
    respond(500, JSON.stringify({ code: 'INTERNAL_ERROR', message: 'こわれた' }), 'application/json')
    list([stub()])
    fireEvent.click(screen.getByRole('button', { name: 'まとめて保存' }))
    expect(await screen.findByRole('alert')).toHaveTextContent('こわれた')
    expect(saved).toBeUndefined()

    respond(200, new Uint8Array([1]), 'application/zip')
    fireEvent.click(screen.getByRole('button', { name: 'まとめて保存' }))
    await waitFor(() => expect(saved).toBeDefined())
    expect(screen.queryByRole('alert')).toBeNull()
  })

  it('古い対象アプリ(404 PATH_NOT_FOUND)では対応していないことを示す', async () => {
    respond(404, JSON.stringify({ code: 'PATH_NOT_FOUND', message: 'パスが定義されていません' }), 'application/json')
    list([stub()])
    fireEvent.click(screen.getByRole('button', { name: 'まとめて保存' }))
    const alert = await screen.findByRole('alert')
    expect(alert).toHaveTextContent('この対象アプリは、まとめての保存に対応していません')
    expect(alert).toHaveTextContent('対象アプリの core を新しくする必要があります。')
    expect(saved).toBeUndefined()
  })

  it('ZIP でなく HTML が返ったときは保存せず失敗にする', async () => {
    respond(200, '<html>ログイン</html>', 'text/html')
    list([stub()])
    fireEvent.click(screen.getByRole('button', { name: 'まとめて保存' }))
    expect(await screen.findByRole('alert')).toHaveTextContent('ログイン')
    expect(saved).toBeUndefined()
  })
})
