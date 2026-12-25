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

  const recording = async (enabled: boolean) => {
    const r = await stack.demoFetch('/sidedoor/v1/recording', {
      method: 'PUT',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({ enabled }),
    })
    expect(r.status).toBe(200)
  }

  /** スタブがなく、記録も止まって空の状態にする。 */
  async function reset() {
    await recording(false)
    await stack.demoFetch('/sidedoor/v1/records', { method: 'DELETE' })
    await stack.clearStubs()
  }

  /** 2回目だけ失敗するアプリの代わりに、2回目の前に例外を投げるスタブを登録する。 */
  async function failStubbed1() {
    const stub = `/sidedoor/v1/stub?${new URLSearchParams({ className: SAMPLE, method: STUBBED1 })}`
    const put = await stack.demoFetch(stub, {
      method: 'PUT',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({ script: `throw new (Java.type('java.lang.IllegalStateException'))('2回目')` }),
    })
    expect(put.status).toBe(200)
  }

  /**
   * 記録を始め、同じ要求の1回目(成功)と2回目(例外のスタブで失敗)を記録して、画面で比べる。
   *
   * @param existing すでに残っている記録の件数
   */
  async function compareFirstAndSecond(page: Page, existing = 0) {
    await page.goto(stack.consoleUrl)
    await page.getByRole('tab', { name: '記録' }).click()
    await expect(page.getByText('記録していません')).toBeVisible()
    await page.getByRole('button', { name: '記録を始める' }).click()
    await expect(page.getByText('記録中', { exact: true })).toBeVisible()

    expect((await stack.demoFetch(STUBBED1_URL)).status).toBe(200)
    await failStubbed1()
    expect((await stack.demoFetch(STUBBED1_URL)).status).toBe(500)

    // 「再読込み」を押さなくても、記録中は一覧に現れる。
    const list = page.getByRole('region', { name: '記録の一覧' })
    await expect(list.getByRole('listitem')).toHaveCount(existing + 2)
    await expect(list.getByRole('listitem').first()).toContainText('500')
    // 同じ要求の成功と失敗は、選ばなくても選ばれている。
    await expect(list.getByRole('listitem').nth(1).getByRole('radio', { name: /^基準/ })).toBeChecked()
    await expect(list.getByRole('listitem').first().getByRole('radio', { name: /^比較先/ })).toBeChecked()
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
    await reset()
    const first = await (await stack.demoFetch(STUBBED1_URL)).text()
    await compareFirstAndSecond(page)

    await page.getByRole('region', { name: 'スタブの候補' })
      .getByRole('button', { name: /^基準と同じ結果のスタブを用意/ }).click()
    await expect(page.getByRole('tab', { name: 'スタブ' })).toHaveAttribute('aria-selected', 'true')
    await expect(page.getByLabel('メソッド')).toHaveValue(STUBBED1)
    const editor = page.getByRole('textbox', { name: '戻り値のスクリプト' })
    const title = /^\/\/ 記録 #\d+ の toBeStubbed1\(Integer,Integer\) と同じ結果にする/
    await expect(editor).toHaveText(title)
    await expect(editor).toContainText('if (arg0 === 3 && arg1 === 4) return 7')
    await expect(editor).toContainText('return proceed()')
    await page.getByRole('button', { name: '引数によらず返す形にする' }).click()
    await expect(editor).toHaveText(new RegExp(`${title.source}\\s*7$`))
    await page.getByRole('button', { name: '同じ引数のときだけ返す形にする' }).click()
    await expect(editor).toContainText('if (arg0 === 3 && arg1 === 4) return 7')
    await expect(page.getByText('記録と同じ結果になることを確かめたスクリプトを入れました。')).toBeVisible()
    expect((await stack.demoFetch(STUBBED1_URL)).status).toBe(500)

    await page.getByRole('button', { name: '登録' }).click()
    await expect(page.getByText('登録しました。')).toBeVisible()
    const again = await stack.demoFetch(STUBBED1_URL)
    expect(again.status).toBe(200)
    expect(await again.text()).toBe(first)
    // 記録にない引数では、元の処理を行う。
    expect(await (await stack.demoFetch('/api/sample/stubbed1/int?p1=10&p2=20')).text()).toBe('30')
  })

  test('ノートパソコンの高さの画面でも、記録がたまっていても、比べた結果がすぐ見える', async ({ page }) => {
    await page.setViewportSize({ width: 1360, height: 700 })
    await reset()
    await recording(true)
    for (let i = 0; i < 30; i++) await stack.demoFetch(`${STUBBED1_URL}&n=${i}`)
    await recording(false)
    await compareFirstAndSecond(page, 30)

    const candidate = page.getByRole('region', { name: 'スタブの候補' })
    await expect(candidate.getByRole('heading', { name: 'スタブの候補' })).toBeInViewport({ ratio: 1 })
    await expect(candidate.getByRole('button', { name: /^基準と同じ結果のスタブを用意/ })).toBeInViewport({ ratio: 1 })
  })

  test('手で選んだ組は、新しい記録が増えても変わらず、「自動で選び直す」で最新の組に戻る', async ({ page }) => {
    await reset()
    await compareFirstAndSecond(page)
    const list = page.getByRole('region', { name: '記録の一覧' })
    const items = list.getByRole('listitem')
    const base = (n: number) => items.nth(n).getByRole('radio', { name: /^基準/ })
    const target = (n: number) => items.nth(n).getByRole('radio', { name: /^比較先/ })
    const auto = list.getByRole('button', { name: '自動で選び直す' })

    // 手で選ぶまでは、新しい失敗に合わせて選び直す。
    expect((await stack.demoFetch(STUBBED1_URL)).status).toBe(500)
    await expect(items).toHaveCount(3)
    await expect(target(0)).toBeChecked()
    await expect(base(2)).toBeChecked()
    await expect(auto).toBeHidden()

    await target(1).check()
    expect((await stack.demoFetch(STUBBED1_URL)).status).toBe(500)
    await expect(items).toHaveCount(4)
    await expect(target(2)).toBeChecked()
    await expect(base(3)).toBeChecked()

    await auto.click()
    await expect(target(0)).toBeChecked()
    await expect(base(3)).toBeChecked()
    await expect(auto).toBeHidden()
  })

  test('比較先に別のリクエストの失敗を選ぶと、基準もそのリクエストの成功に替わる', async ({ page }) => {
    await reset()
    await recording(true)
    const urls = [STUBBED1_URL, `${STUBBED1_URL}&n=other`]
    for (const u of urls) expect((await stack.demoFetch(u)).status).toBe(200)
    await failStubbed1()
    for (const u of urls) expect((await stack.demoFetch(u)).status).toBe(500)

    await page.goto(stack.consoleUrl)
    await page.getByRole('tab', { name: '記録' }).click()
    const list = page.getByRole('region', { name: '記録の一覧' })
    const items = list.getByRole('listitem')
    await expect(items).toHaveCount(4)
    await expect(items.nth(0).getByRole('radio', { name: /^比較先/ })).toBeChecked()
    await expect(items.nth(2).getByRole('radio', { name: /^基準/ })).toBeChecked()

    await items.nth(1).getByRole('radio', { name: /^比較先/ }).check()
    await expect(items.nth(3).getByRole('radio', { name: /^基準/ })).toBeChecked()
    await list.getByRole('button', { name: '比べる' }).click()
    await expect(page.getByRole('region', { name: 'スタブの候補' })).toContainText('例外が違う')
  })

  test('「記録」のタブでは対象の欄を隠し、タブの位置は変わらない', async ({ page }) => {
    await page.goto(stack.consoleUrl)
    const tab = page.getByRole('tab', { name: '記録' })
    const before = await tab.boundingBox()
    await expect(page.getByLabel('クラス')).toBeVisible()
    await tab.click()
    await expect(page.getByLabel('クラス')).toBeHidden()
    expect(await tab.boundingBox()).toEqual(before)
    await page.getByRole('tab', { name: '呼出し' }).click()
    await expect(page.getByLabel('クラス')).toBeVisible()
  })

  test('対象アプリが記録しているのは、始めてから止めるまでの要求だけ', async () => {
    const requests = async () => (await (await stack.demoFetch('/sidedoor/v1/records')).json()).records
      .map((r: { request: string }) => r.request)
    await reset()
    await stack.demoFetch(`${STUBBED1_URL}&n=before`)
    await recording(true)
    await stack.demoFetch(`${STUBBED1_URL}&n=during`)
    await expect.poll(requests).toEqual([`GET ${STUBBED1_URL}&n=during`])
    await recording(false)
    await stack.demoFetch(`${STUBBED1_URL}&n=after`)
    expect(await requests()).toEqual([`GET ${STUBBED1_URL}&n=during`])
  })
})
