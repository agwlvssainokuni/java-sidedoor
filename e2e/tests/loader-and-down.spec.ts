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
import { startStack, type Stack } from '../helpers/stack'
import { EXPECTED_SECURITY_HEADERS, securityHeaders } from '../helpers/ui'

const STUBBED1_URL = '/api/sample/stubbed1/int?p1=1030&p2=204'

test.describe('起動時ロード', () => {
  let stack: Stack
  test.beforeAll(async () => {
    stack = await startStack({ loader: true, console: false })
  })
  test.afterAll(async () => {
    await stack?.stop()
  })

  test('起動直後から 9999 が返る', async () => {
    // 一括登録は HTTP の受付開始より前に終わっているため、待たずに確かめる。
    expect(await (await stack.demoFetch(STUBBED1_URL)).text()).toBe('9999')
  })
})

test.describe('対象アプリの停止', () => {
  let stack: Stack
  test.beforeAll(async () => {
    stack = await startStack({})
    await stack.stopDemo()
  })
  test.afterAll(async () => {
    await stack?.stop()
  })

  test('console は 502 BACKEND_UNAVAILABLE を返す', async () => {
    const r = await fetch(stack.consoleUrl + '/sidedoor/v1/beans')
    expect(r.status).toBe(502)
    expect((await r.json()).code).toBe('BACKEND_UNAVAILABLE')
    expect(securityHeaders(r)).toEqual(EXPECTED_SECURITY_HEADERS)
  })

  test('画面にエラーが表示される', async ({ page }) => {
    await page.goto(stack.consoleUrl)
    await expect(page.getByText('BACKEND_UNAVAILABLE').first()).toBeVisible()
  })

  test('静的な応答にもセキュリティヘッダがある', async () => {
    for (const p of ['/', '/no-such-path']) {
      expect(securityHeaders(await fetch(stack.consoleUrl + p))).toEqual(EXPECTED_SECURITY_HEADERS)
    }
  })
})
