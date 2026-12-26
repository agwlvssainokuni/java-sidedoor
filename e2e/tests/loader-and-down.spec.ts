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

test.describe('対象アプリの起動し直し', () => {
  let stack: Stack
  test.beforeAll(async () => {
    stack = await startStack({ demoKey: 'restart-key', consoleKey: 'restart-key' })
  })
  test.afterAll(async () => {
    await stack?.stop()
  })

  test('前の記録の比較の結果を閉じ、振り直された番号で別の記録を操作しない', async ({ page }) => {
    const order = async (orderNo: string) =>
      (await stack.demoFetch('/api/orders', {
        method: 'POST',
        headers: { 'Content-Type': 'application/json' },
        body: JSON.stringify({ orderNo, customerId: 'C001', productCode: 'P002', quantity: 1 }),
      })).status
    await page.goto(stack.consoleUrl)
    await page.getByRole('tab', { name: '記録' }).click()
    await page.getByRole('button', { name: '記録を始める' }).click()
    await expect(page.getByText('記録中', { exact: true })).toBeVisible()
    expect(await order('K-001')).toBe(201)
    expect(await order('K-001')).toBe(409)
    const items = page.getByRole('region', { name: '記録の一覧' }).getByRole('listitem')
    await expect(items).toHaveCount(2)
    await page.getByRole('button', { name: '比べる' }).click()
    const candidate = page.getByRole('region', { name: 'スタブの候補' })
    await expect(candidate).toContainText('"K-001"')

    await stack.restartDemo()
    await expect(page.getByText('前の記録の比較の結果と内容を閉じました。')).toBeInViewport({ ratio: 1 })
    await expect(candidate).toHaveCount(0)

    // 続けて記録を始めれば、同じ番号の新しい記録を比べられる。
    await page.getByRole('button', { name: '記録を始める' }).click()
    await expect(page.getByText('記録中', { exact: true })).toBeVisible()
    expect(await order('K-002')).toBe(201)
    expect(await order('K-002')).toBe(409)
    await expect(items).toHaveCount(2)
    await page.getByRole('button', { name: '比べる' }).click()
    await expect(page.getByText('基準 #1 と比較先 #2 を比べました。')).toBeVisible()
    await expect(candidate).toContainText('"K-002"')

    // 一覧を取り直していない間に起動し直し、同じ番号の記録ができても、そちらのスクリプトは作らない。
    await page.getByRole('checkbox', { name: '自動で更新' }).uncheck()
    await stack.restartDemo()
    await stack.startRecording()
    expect(await order('K-003')).toBe(201)
    await candidate.getByRole('button', { name: /^基準と同じ結果のスタブを用意/ }).click()
    await expect(candidate).toContainText('記録 1 がありません。記録は、消したときと、対象アプリを起動し直したときになくなります')
  })
})
