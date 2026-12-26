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

import { fetchStub, fetchStubArchive, invoke } from './api'

function respond(status: number, body: string, contentType = 'application/json') {
  vi.stubGlobal('fetch', vi.fn(async () => new Response(body, { status, headers: { 'Content-Type': contentType } })))
}

afterEach(() => vi.unstubAllGlobals())

describe('api の失敗の区別', () => {
  it('HTTP エラーはエラー本文を持つ', async () => {
    respond(422, JSON.stringify({ code: 'SCRIPT_ERROR', message: 'bad' }))
    const r = await invoke({ className: 'a.B', method: 'm()' })
    expect(r).toMatchObject({ ok: false, failure: { type: 'http', status: 422, error: { code: 'SCRIPT_ERROR' } } })
  })

  it('401 は認証の失敗として区別する(本文が空でもよい)', async () => {
    respond(401, '')
    const r = await invoke({ className: 'a.B', method: 'm()' })
    expect(r).toMatchObject({ ok: false, failure: { type: 'unauthorized' } })
  })

  it('JSON でない応答は not-json', async () => {
    respond(200, '<html>login</html>', 'text/html')
    const r = await fetchStub('a.B', 'm()')
    expect(r).toMatchObject({ ok: false, failure: { type: 'not-json', status: 200, snippet: '<html>login</html>' } })
  })

  it('通信エラーは network', async () => {
    vi.stubGlobal('fetch', vi.fn(async () => { throw new TypeError('Failed to fetch') }))
    const r = await fetchStub('a.B', 'm()')
    expect(r).toMatchObject({ ok: false, failure: { type: 'network', message: 'Failed to fetch' } })
  })

  it('中断は aborted', async () => {
    const c = new AbortController()
    vi.stubGlobal('fetch', vi.fn(async () => { c.abort(); throw new DOMException('x', 'AbortError') }))
    const r = await fetchStub('a.B', 'm()', c.signal)
    expect(r).toMatchObject({ ok: false, failure: { type: 'aborted' } })
  })

  it('本文は JSON で送る', async () => {
    respond(200, '{"outcome":"RETURNED"}')
    await invoke({ className: 'a.B', method: 'm()', script: '1' })
    const [url, init] = vi.mocked(fetch).mock.calls[0]!
    expect(url).toBe('/sidedoor/v1/invocations')
    expect((init as RequestInit).headers).toMatchObject({ 'Content-Type': 'application/json' })
    expect(JSON.parse((init as RequestInit).body as string)).toEqual({ className: 'a.B', method: 'm()', script: '1' })
  })
})

describe('fetchStubArchive', () => {
  it('application/zip の成功は Blob で返す', async () => {
    respond(200, 'PK', 'application/zip')
    const r = await fetchStubArchive()
    expect(r.ok && (await r.data.text())).toBe('PK')
    expect(vi.mocked(fetch).mock.calls[0]![1]).toMatchObject({ headers: { Accept: 'application/zip' } })
  })

  it('成功でも ZIP でなければ not-json(ログイン画面の HTML など)', async () => {
    respond(200, '<html>login</html>', 'text/html')
    expect(await fetchStubArchive()).toMatchObject({ ok: false, failure: { type: 'not-json', status: 200 } })
    respond(200, '{"stubs":[]}', 'application/json')
    expect(await fetchStubArchive()).toMatchObject({ ok: false, failure: { type: 'not-json', status: 200 } })
  })

  it('エラーの分類は JSON の API と同じ', async () => {
    respond(404, JSON.stringify({ code: 'PATH_NOT_FOUND', message: 'x' }))
    expect(await fetchStubArchive()).toMatchObject({ ok: false, failure: { type: 'http', status: 404 } })
    respond(401, '')
    expect(await fetchStubArchive()).toMatchObject({ ok: false, failure: { type: 'unauthorized' } })
    vi.stubGlobal('fetch', vi.fn(async () => { throw new TypeError('Failed to fetch') }))
    expect(await fetchStubArchive()).toMatchObject({ ok: false, failure: { type: 'network' } })
  })
})
