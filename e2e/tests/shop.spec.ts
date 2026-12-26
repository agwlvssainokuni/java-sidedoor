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

import path from 'node:path'
import { expect, test } from '../helpers/fixtures'
import { root, startStack, type Stack } from '../helpers/stack'

test.describe('demo の注文の画面', () => {
  let stack: Stack
  test.beforeAll(async () => {
    stack = await startStack({ demoKey: 'shop-key', cliKey: 'shop-key', console: false })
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
    // 試し方の手順は、初めから見えている。
    await expect(page.getByText('「記録を始める」')).toBeInViewport()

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
    // A-001 に当てたスタブが残っていても効かないよう、使った番号には戻らない。
    await expect(page.locator('#order-no')).toHaveValue('A-002')
    await submit.click()
    await expect(orders).toHaveCount(1)
    await expect(results.first()).toContainText('成功 201')
    await expect(page.getByText('成功と返りましたが')).toHaveCount(0)
  })

  test('成功しても登録や出荷がされていなければ、結果に添えて知らせる', async ({ page }) => {
    const note = '成功と返りましたが'
    await stack.demoFetch('/api/shop/reset', { method: 'POST' })
    await stack.clearStubs()
    expect((await stack.runCli(['stub', 'put', path.join(root, 'demo', 'shop-stubs', 'rollback')])).code).toBe(0)

    await page.goto(stack.demoUrl)
    const first = page.getByRole('region', { name: '結果' }).getByRole('listitem').first()
    const submit = page.getByRole('button', { name: '注文する' })
    await expect(page.locator('#order-no')).toHaveValue('A-001')
    await submit.click()
    await expect(first).toContainText('成功 201')
    await expect(first).toContainText(`${note}、注文の一覧にありません`)

    // 本当に登録されれば、添えない。
    await stack.clearStubs()
    await page.getByRole('button', { name: '新しい注文番号' }).click()
    await submit.click()
    await expect(first).toContainText('注文 A-002')
    await expect(page.getByRole('region', { name: '注文の一覧' }).locator('tbody tr')).toHaveCount(1)
    await expect(first).not.toContainText(note)

    const target = new URLSearchParams({ className: 'cherry.sidedoor.demo.shop.service.ShipmentService', method: 'ship' })
    const stubbed = await stack.demoFetch(`/sidedoor/v1/stub?${target}`, {
      method: 'PUT',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({ script: "appctx.getBean('orderService').find(arg0)" }),
    })
    expect(stubbed.status).toBe(200)
    await page.getByRole('button', { name: '出荷する' }).click()
    await expect(first).toContainText('出荷 A-002')
    await expect(first).toContainText(`${note}、注文の一覧では出荷済みになっていません`)
  })

  test('スタブの誤りで失敗したときは、原因の確かめ方を示す', async ({ page }) => {
    await stack.demoFetch('/api/shop/reset', { method: 'POST' })
    await stack.clearStubs()
    const target = new URLSearchParams({ className: 'cherry.sidedoor.demo.shop.repository.StockRepository', method: 'decrease' })
    const stubbed = await stack.demoFetch(`/sidedoor/v1/stub?${target}`, {
      method: 'PUT',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({ script: "'abc'" }),
    })
    expect(stubbed.status).toBe(200)

    await page.goto(stack.demoUrl)
    await expect(page.locator('#order-no')).toHaveValue('A-001')
    await page.getByRole('button', { name: '注文する' }).click()
    const first = page.getByRole('region', { name: '結果' }).getByRole('listitem').first()
    await expect(first).toContainText('失敗 500')
    await expect(first).toContainText('アプリの中でエラーが起きました。原因は、Web コンソールの「記録」')
    await stack.clearStubs()
  })
})
