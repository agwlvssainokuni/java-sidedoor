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

test.describe('demo の注文の画面', () => {
  let stack: Stack
  test.beforeAll(async () => {
    stack = await startStack({ demoKey: 'shop-key', console: false })
  })
  test.afterAll(async () => {
    await stack?.stop()
  })

  test('注文・送り直し・出荷ができ、初期の状態に戻せる。一覧の取得は記録に残らない', async ({ page }) => {
    const enabled = await stack.demoFetch('/sidedoor/v1/recording', {
      method: 'PUT',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({ enabled: true }),
    })
    expect(enabled.status).toBe(200)

    // Web コンソールと左右に並べたくらいの幅でも、結果が送ったボタンと一緒に見える。
    await page.setViewportSize({ width: 720, height: 800 })
    await page.goto(stack.demoUrl)
    const results = page.getByRole('region', { name: '結果' }).getByRole('listitem')
    const orders = page.getByRole('region', { name: '注文の一覧' }).locator('tbody tr')
    const submit = page.getByRole('button', { name: '注文する' })
    await expect(page.locator('#order-no')).toHaveValue('A-001')

    await submit.focus()
    await page.keyboard.press('Enter')
    await expect(results).toHaveCount(1)
    await expect(results.first()).toContainText('成功 201')
    await expect(submit).toBeInViewport({ ratio: 1 })
    await expect(results.first()).toBeInViewport({ ratio: 1 })
    await expect(orders).toHaveCount(1)

    // 続けて Enter を押せば、同じ注文を送り直せる。
    await expect(submit).toBeFocused()
    await expect(submit).not.toHaveAttribute('aria-disabled', 'true')
    await page.keyboard.press('Enter')
    await expect(results).toHaveCount(2)
    await expect(results.first()).toContainText('失敗 409')
    await expect(results.first()).toContainText('在庫が足りません')

    await page.getByRole('button', { name: '出荷する' }).click()
    await expect(results.first()).toContainText('TRK-A-001')
    await expect(orders.first()).toContainText('出荷済み')

    const requests = async () => (await (await stack.demoFetch('/sidedoor/v1/records')).json()).records
      .map((r: { request: string }) => r.request)
    await expect.poll(requests).toEqual(['POST /api/shipments', 'POST /api/orders', 'POST /api/orders'])

    await page.getByRole('button', { name: '初期の状態に戻す' }).click()
    await page.getByRole('button', { name: '戻す', exact: true }).click()
    await expect(orders).toHaveCount(0)
    await submit.click()
    await expect(orders).toHaveCount(1)
    await expect(results.first()).toContainText('成功 201')
  })
})
