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

import type { ApiError, BeanInfo, MethodInfo, NewStub, StubInfo, StubList } from '../types'
import { json } from './helpers'

// 対象アプリの API(/sidedoor/v1)の偽物。fetch を差し替えて、要求を記録し、応答を返す。
// 本体からは import しない(配布物に入らない)。
//
// サーバは要求の時点で処理し、応答だけを gate で遅らせる。
// ファイルごとの違いは、handlers の該当のキー('GET /beans' など)を上書きして表す。

/** 登録済みのスタブ。回数は、省けば 0。 */
export type Stub = NewStub & Partial<StubInfo>

/** 同じメソッドの中で、同じ名前か(名前なしは、省略も空文字も同じ)。 */
const sameStub = (x: Stub, cn: string | null, m: string | null, name: string | null) =>
  x.className === cn && x.method === m && (x.name ?? '') === (name ?? '')

/** 応答の形。 */
const stubView = (s: Stub): StubInfo => ({ runs: 0, replaced: 0, failed: 0, skipped: 0, ...s })

export interface Call {
  /** 'GET /beans' のような、メソッドと(/sidedoor/v1 を除いた)パス。 */
  key: string
  method: string
  path: string
  params: URLSearchParams
  body?: any
}
export type Handler = (call: Call) => Response | Promise<Response>

export interface FakeServer {
  /** 届いた要求(順に)。 */
  calls: Call[]
  /** 登録済みのスタブ。既定の handlers が読み書きする。 */
  stubs: Stub[]
  /** 対象アプリが起動した時刻。GET /stubs に付く。restart で変わる。 */
  startedAt: string
  /** 対象アプリに組み込んだ core の版。GET /stubs に付く。なければ付けない(版が分からない)。 */
  coreVersion?: string
  /** 対象アプリの起動し直し。起動の時刻が変わり、登録済みのスタブはなくなる。 */
  restart: () => void
  /**
   * キー('PUT /stub'、または 'PUT /stub a()'、名前つきは 'PUT /stub a()@x' のように、メソッド名か id を足したもの)ごとに、応答を一度だけ遅らせる。
   * 解くまで、応答は返らない。
   */
  gate: Record<string, Promise<void> | undefined>
  /** 中断しても応答が届いてしまう状況(中断の直前に届いた応答など)を再現する。 */
  ignoreAbort: boolean
  /** 真なら、すべての要求に 502(BACKEND_UNAVAILABLE)を返す。 */
  down: boolean
  /** キーごとの応答。上書き、または包んで差し替える。ないキーは 404。 */
  handlers: Record<string, Handler>
  /** 届いた要求のキーだけ。 */
  keys: () => string[]
  /** そのキーの要求が届いた回数。 */
  count: (key: string) => number
  /** 本体を持つ要求の本体だけ。 */
  bodies: () => any[]
}

const START_0 = '2026-12-27T10:00:00.000+09:00'

export const notFound = (message: string) => json<ApiError>(404, { code: 'X', message })
export const backendDown = () => json<ApiError>(502, { code: 'BACKEND_UNAVAILABLE', message: 'down' })

/** 既定は、クラス app.Svc に a() と b() があり、スタブを保持する対象アプリ。 */
export function installFakeServer(): FakeServer {
  let starts = 0
  const server: FakeServer = {
    calls: [],
    stubs: [],
    startedAt: START_0,
    restart: () => {
      server.startedAt = `2026-12-27T10:00:0${++starts}.000+09:00`
      server.stubs = []
    },
    gate: {},
    ignoreAbort: false,
    down: false,
    keys: () => server.calls.map((c) => c.key),
    count: (key) => server.calls.filter((c) => c.key === key).length,
    bodies: () => server.calls.filter((c) => c.body !== undefined).map((c) => c.body),
    handlers: {
      'GET /beans': () => json<{ beans: BeanInfo[] }>(200, { beans: [{ beanName: 'svc', className: 'app.Svc' }] }),
      'GET /methods': (c) => json<{ methods: MethodInfo[] }>(200, {
        methods: ['a()', 'b()'].map((x) => ({
          method: x, shortMethod: x, returnType: 'int', declaringClass: c.params.get('className')!,
        })),
      }),
      'GET /stubs': () => json<StubList>(200, { startedAt: server.startedAt, ...(server.coreVersion ? { version: server.coreVersion } : {}), stubs: server.stubs.map(stubView) }),
      // Web コンソール自身の API('/console')。対象アプリの API ではない。
      'GET /console/target': () => json(200, { url: 'http://localhost:8080' }),
      'PUT /stub': (c) => {
        const cn = c.params.get('className')!
        const m = c.params.get('method')!
        const name = c.params.get('name') ?? ''
        // サーバは、ファイル名に使えない名前を断る。
        if (/[\\/:*?"<>|]/.test(name)) return json<ApiError>(400, { code: 'INVALID_REQUEST', message: `name が使えません: ${name}` })
        const s: Stub = { className: cn, method: m, ...(name ? { name } : {}), script: c.body.script as string }
        server.stubs = [...server.stubs.filter((x) => !sameStub(x, cn, m, name)), s]
        return json(200, stubView(s))
      },
      'DELETE /stub': (c) => {
        const n = server.stubs.length
        server.stubs = server.stubs.filter((x) => !sameStub(x, c.params.get('className'), c.params.get('method'), c.params.get('name')))
        return json(200, { removed: n - server.stubs.length })
      },
      'DELETE /stubs': () => {
        const n = server.stubs.length
        server.stubs = []
        return json(200, { removed: n })
      },
    },
  }
  vi.stubGlobal('fetch', vi.fn(async (url: string, init?: RequestInit) => {
    const u = new URL(url, 'http://x')
    const method = init?.method ?? 'GET'
    const path = u.pathname.replace('/sidedoor/v1', '')
    const call: Call = {
      key: `${method} ${path}`, method, path, params: u.searchParams,
      body: init?.body ? JSON.parse(init.body as string) : undefined,
    }
    server.calls.push(call)
    if (server.down) return backendDown()
    const res = (server.handlers[call.key] ?? (() => notFound(call.key)))(call)
    const detail = u.searchParams.get('method') ?? u.searchParams.get('id')
    const named = u.searchParams.get('name') ? `${call.key} ${detail}@${u.searchParams.get('name')}` : ''
    const gk = [named, `${call.key} ${detail ?? ''}`.trim(), call.key].filter(Boolean).find((k) => server.gate[k])
    if (gk) {
      const g = server.gate[gk]
      delete server.gate[gk] // 一度だけ遅らせる
      await g
    }
    if (init?.signal?.aborted && !server.ignoreAbort) throw new DOMException('aborted', 'AbortError')
    return res
  }))
  return server
}
