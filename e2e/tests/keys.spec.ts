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
import { EXPECTED_SECURITY_HEADERS, securityHeaders } from '../helpers/ui'
import path from 'node:path'

const INVOKE_SAMPLES = path.join(root, 'demo', 'invoke-samples')
const BEANS = '/sidedoor/v1/beans'

test.describe('demo だけに共有キー', () => {
  let stack: Stack
  test.beforeAll(async () => {
    stack = await startStack({ demoKey: 'demo-only' })
  })
  test.afterAll(async () => {
    await stack?.stop()
  })

  test('CLI(キーなし)は失敗して 1', async () => {
    const r = await stack.runCli(['invoke', INVOKE_SAMPLES])
    expect(r.code).toBe(1)
  })

  test('console 経由は 502 BACKEND_UNAUTHORIZED', async () => {
    const r = await fetch(stack.consoleUrl + BEANS)
    expect(r.status).toBe(502)
    expect((await r.json()).code).toBe('BACKEND_UNAUTHORIZED')
    expect(securityHeaders(r)).toEqual(EXPECTED_SECURITY_HEADERS)
  })

  test('画面にも BACKEND_UNAUTHORIZED が出る', async ({ page }) => {
    await page.goto(stack.consoleUrl)
    await expect(page.getByText('BACKEND_UNAUTHORIZED').first()).toBeVisible()
  })
})

test.describe('console だけに共有キー', () => {
  let stack: Stack
  test.beforeAll(async () => {
    stack = await startStack({ consoleKey: 'console-only' })
  })
  test.afterAll(async () => {
    await stack?.stop()
  })

  test('console 経由で成功する', async () => {
    const r = await fetch(stack.consoleUrl + BEANS)
    expect(r.status).toBe(200)
  })

  test('CLI も console 経由で成功する', async () => {
    const r = await stack.runCli(['invoke', INVOKE_SAMPLES], { url: stack.consoleUrl })
    expect(r.code).toBe(0)
  })

  test('画面で Bean の一覧が使える', async ({ page }) => {
    await page.goto(stack.consoleUrl)
    await page.getByLabel('クラス').fill('cherry.sidedoor.demo.SampleService')
    await page.getByLabel('クラス').press('Enter')
    await expect(page.getByLabel('メソッド').locator('option[value="toBeInvoked0()"]')).toBeAttached()
  })
})

test.describe('CLI だけに共有キー', () => {
  let stack: Stack
  test.beforeAll(async () => {
    stack = await startStack({ cliKey: 'cli-only', console: false })
  })
  test.afterAll(async () => {
    await stack?.stop()
  })

  test('CLI で成功する(対象アプリは共有キーを要求しない)', async () => {
    const r = await stack.runCli(['invoke', INVOKE_SAMPLES])
    expect(r.code).toBe(0)
  })
})
