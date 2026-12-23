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

import { expect, test } from '../helpers/fixtures'
import { root, startStack, type Stack } from '../helpers/stack'
import { EXPECTED_SECURITY_HEADERS, SAMPLE, securityHeaders, selectTarget, setScript } from '../helpers/ui'
import path from 'node:path'

// alice は平文、bob は {bcrypt}(パスワード bobpass)。
const ALICE = { username: 'alice', password: 'alicepass' }
const BOB = { username: 'bob', password: 'bobpass' }
const BOB_HASH = '{bcrypt}$2y$10$dZH0p9oOfkfYwcEM.CrwQO4L5vs8K0u/Wss83q/b6zBCNWDC9jXZm'
const basic = (u: { username: string; password: string }) =>
  'Basic ' + Buffer.from(`${u.username}:${u.password}`).toString('base64')

const KEY = 'shared-secret'
const STUB = `/sidedoor/v1/stub?className=${SAMPLE}&method=toBeStubbed1(java.lang.Integer,java.lang.Integer)`

test.describe('console の利用者(alice: 平文、bob: bcrypt)', () => {
  let stack: Stack
  test.beforeAll(async () => {
    stack = await startStack({
      demoKey: KEY,
      consoleKey: KEY,
      users: [ALICE, { username: BOB.username, password: BOB_HASH }],
    })
  })
  test.afterAll(async () => {
    await stack?.stop()
  })
  test.beforeEach(async () => {
    await stack.clearStubs()
  })

  const put = (authorization?: string) =>
    fetch(stack.consoleUrl + STUB, {
      method: 'PUT',
      headers: { 'Content-Type': 'application/json', ...(authorization ? { Authorization: authorization } : {}) },
      body: JSON.stringify({ script: '9999' }),
    })

  test('認証なし・誤りは 401 で、demo に届かない', async () => {
    const bad = [
      undefined,
      basic({ username: 'alice', password: 'wrong' }),
      basic({ username: 'Alice', password: ALICE.password }), // 利用者名は大文字小文字を区別する
      basic({ username: 'bob', password: BOB_HASH }), // ハッシュそのものでは通らない
    ]
    for (const a of bad) {
      const r = await put(a)
      expect(r.status).toBe(401)
      expect(securityHeaders(r)).toEqual(EXPECTED_SECURITY_HEADERS)
    }
    expect((await (await stack.demoFetch('/sidedoor/v1/stubs')).json()).stubs).toEqual([])
    // 画面(静的ファイル)も同様
    expect((await fetch(stack.consoleUrl + '/')).status).toBe(401)
  })

  test('2人とも正しい資格情報で成功する', async () => {
    for (const u of [ALICE, BOB]) {
      const r = await put(basic(u))
      expect(r.status).toBe(200)
      expect((await (await stack.demoFetch('/sidedoor/v1/stubs')).json()).stubs).toHaveLength(1)
      await stack.clearStubs()
    }
  })

  test('CLI を console 経由(--basic-auth)で使える', async () => {
    const samples = path.join(root, 'demo', 'invoke-samples')
    for (const u of [ALICE, BOB]) {
      const r = await stack.runCli(['invoke', samples, '--basic-auth', `${u.username}:${u.password}`], {
        url: stack.consoleUrl,
        key: null,
      })
      expect(r.code).toBe(0)
    }
    const noAuth = await stack.runCli(['invoke', samples], { url: stack.consoleUrl, key: null })
    expect(noAuth.code).toBe(1)
  })

  test.describe('画面', () => {
    test.use({ httpCredentials: { username: BOB.username, password: BOB.password } })
    test('bob で画面から呼び出せる', async ({ page }) => {
      await page.goto(stack.consoleUrl)
      await selectTarget(page, SAMPLE, 'toBeInvoked1(long,long)')
      await setScript(page, '引数のスクリプト', '[3, 4]')
      await page.getByRole('button', { name: '実行' }).click()
      await expect(page.getByRole('region', { name: '結果' })).toContainText('7')
    })
  })
})
