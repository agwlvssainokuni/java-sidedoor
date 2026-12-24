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

import type { Page } from '@playwright/test'
import { expect, test } from '../helpers/fixtures'
import { startStack, type Stack } from '../helpers/stack'
import { SAMPLE } from '../helpers/ui'

const STUBBED1 = 'toBeStubbed1(java.lang.Integer,java.lang.Integer)'
const STUBBED1_URL = '/api/sample/stubbed1/int?p1=3&p2=4'

test.describe('呼出しの記録と比較', () => {
  let stack: Stack
  test.beforeAll(async () => {
    stack = await startStack({ demoKey: 'record-key', consoleKey: 'record-key' })
  })
  test.afterAll(async () => {
    await stack?.stop()
  })

  /** 記録を始め、同じ要求の1回目(成功)と2回目(例外のスタブで失敗)を記録して、画面で比べる。 */
  async function compareFirstAndSecond(page: Page) {
    await page.goto(stack.consoleUrl)
    await page.getByRole('tab', { name: '記録' }).click()
    await expect(page.getByText('記録していません')).toBeVisible()
    await page.getByRole('button', { name: '記録を始める' }).click()
    await expect(page.getByText('記録中', { exact: true })).toBeVisible()

    // 2回目だけ失敗するアプリの代わりに、2回目の前に例外を投げるスタブを登録する。
    expect((await stack.demoFetch(STUBBED1_URL)).status).toBe(200)
    const stub = `/sidedoor/v1/stub?${new URLSearchParams({ className: SAMPLE, method: STUBBED1 })}`
    const put = await stack.demoFetch(stub, {
      method: 'PUT',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({ script: `throw new (Java.type('java.lang.IllegalStateException'))('2回目')` }),
    })
    expect(put.status).toBe(200)
    expect((await stack.demoFetch(STUBBED1_URL)).status).toBe(500)

    const list = page.getByRole('region', { name: '記録の一覧' })
    await expect(async () => {
      await list.getByRole('button', { name: '再読込み' }).click()
      await expect(list.getByRole('listitem')).toHaveCount(2, { timeout: 1000 })
    }).toPass()
    await expect(list.getByRole('listitem').first()).toContainText('500')
    await list.getByRole('listitem').last().getByRole('radio', { name: /^基準/ }).check()
    await list.getByRole('listitem').first().getByRole('radio', { name: /^比較先/ }).check()
    await list.getByRole('button', { name: '比べる' }).click()
  }

  test('同じ要求の1回目と2回目を比べ、候補のメソッドのスタブを用意する', async ({ page }) => {
    await compareFirstAndSecond(page)

    const candidate = page.getByRole('region', { name: 'スタブの候補' })
    await expect(candidate).toContainText('例外が違う')
    await expect(candidate).toContainText('SampleService#toBeStubbed1(Integer,Integer)')
    await expect(candidate).toContainText('java.lang.IllegalStateException: 2回目')

    await candidate.getByRole('button', { name: /^スタブを用意/ }).click()
    await expect(page.getByRole('tab', { name: 'スタブ' })).toHaveAttribute('aria-selected', 'true')
    await expect(page.getByLabel('クラス')).toHaveValue(SAMPLE)
    await expect(page.getByLabel('メソッド')).toHaveValue(STUBBED1)
  })

  test('基準と同じ結果のスタブを用意すると、スクリプトが入り、登録すると失敗していた要求が戻る', async ({ page }) => {
    await stack.demoFetch('/sidedoor/v1/recording', {
      method: 'PUT',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({ enabled: false }),
    })
    await stack.demoFetch('/sidedoor/v1/records', { method: 'DELETE' })
    await stack.clearStubs()
    const first = await (await stack.demoFetch(STUBBED1_URL)).text()
    await stack.clearStubs()
    await compareFirstAndSecond(page)

    await page.getByRole('region', { name: 'スタブの候補' })
      .getByRole('button', { name: /^基準と同じ結果のスタブを用意/ }).click()
    await expect(page.getByRole('tab', { name: 'スタブ' })).toHaveAttribute('aria-selected', 'true')
    await expect(page.getByLabel('メソッド')).toHaveValue(STUBBED1)
    await expect(page.getByRole('textbox', { name: '戻り値のスクリプト' }))
      .toHaveText(/^\/\/ 記録 #\d+ の toBeStubbed1\(Integer,Integer\) と同じ結果にする\s*7$/)
    await expect(page.getByText('記録と同じ結果になることを確かめたスクリプトを入れました。')).toBeVisible()
    expect((await stack.demoFetch(STUBBED1_URL)).status).toBe(500)

    await page.getByRole('button', { name: '登録' }).click()
    await expect(page.getByText('登録しました。')).toBeVisible()
    const again = await stack.demoFetch(STUBBED1_URL)
    expect(again.status).toBe(200)
    expect(await again.text()).toBe(first)
  })

  test('対象アプリが記録しているのは、始めてから止めるまでの要求だけ', async () => {
    const recording = (enabled: boolean) => stack.demoFetch('/sidedoor/v1/recording', {
      method: 'PUT',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({ enabled }),
    })
    const requests = async () => (await (await stack.demoFetch('/sidedoor/v1/records')).json()).records
      .map((r: { request: string }) => r.request)
    await stack.clearStubs()
    await recording(false)
    await stack.demoFetch('/sidedoor/v1/records', { method: 'DELETE' })
    await stack.demoFetch(`${STUBBED1_URL}&n=before`)
    await recording(true)
    await stack.demoFetch(`${STUBBED1_URL}&n=during`)
    await expect.poll(requests).toEqual([`GET ${STUBBED1_URL}&n=during`])
    await recording(false)
    await stack.demoFetch(`${STUBBED1_URL}&n=after`)
    expect(await requests()).toEqual([`GET ${STUBBED1_URL}&n=during`])
  })
})
