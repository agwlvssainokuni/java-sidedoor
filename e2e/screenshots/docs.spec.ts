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

import { mkdirSync } from 'node:fs'
import path from 'node:path'
import type { Locator, Page, Route } from '@playwright/test'
import { expect, test } from '../helpers/fixtures'
import { root, startStack } from '../helpers/stack'
import { SAMPLE, selectTarget, setScript } from '../helpers/ui'

// 利用者向けの文書に載せる画面キャプチャ。使い方は e2e/README.md を参照。

const DOCS_IMAGES = path.join(root, 'docs', 'images')
const DEMO_IMAGES = path.join(root, 'demo', 'images')

/** 撮り直しても画像が変わらないよう、画面に出る日時はすべてここから決める。 */
const BASE_TIME = Date.parse('2026-01-15T10:00:00+09:00')
const JST_OFFSET = 9 * 3600 * 1000
const FIXED_DATETIME = '2026-01-15T10:00:00'
const DATETIME = /\d{4}-\d{2}-\d{2}T\d{2}:\d{2}:\d{2}(?:\.\d+)?(?:Z|[+-]\d{2}:\d{2})?/g

/** JSON の中の日時を固定する。startedAt は記録の id 秒ずつ進め、文字列の中の日時は1つの値にする。 */
function fixDates(value: unknown, id?: number): unknown {
  if (typeof value === 'string') return value.replace(DATETIME, FIXED_DATETIME)
  if (Array.isArray(value)) return value.map((v) => fixDates(v, id))
  if (value !== null && typeof value === 'object') {
    const obj = value as Record<string, unknown>
    const own = typeof obj.id === 'number' ? obj.id : id
    return Object.fromEntries(
      Object.entries(obj).map(([k, v]) => [
        k,
        k === 'startedAt' && typeof v === 'string' && own !== undefined
          ? new Date(BASE_TIME + own * 1000 + JST_OFFSET).toISOString().slice(0, 19) + '+09:00'
          : fixDates(v, own),
      ]),
    )
  }
  return value
}

/** 応答の JSON の日時を書き換えて返す。 */
async function rewrite(route: Route) {
  const response = await route.fetch()
  const type = response.headers()['content-type'] ?? ''
  if (!type.includes('json')) return route.fulfill({ response })
  const body = fixDates(await response.json())
  const headers = Object.fromEntries(Object.entries(response.headers()).filter(([k]) => k !== 'content-length' && k !== 'content-encoding'))
  return route.fulfill({ response, body: JSON.stringify(body), headers })
}

async function pinDates(page: Page, pattern: string) {
  await page.clock.setFixedTime(BASE_TIME)
  await page.route(pattern, rewrite)
}

/** フォーカスの枠・マウスのホバー・読込み中の表示が写らない状態にする。 */
async function settle(page: Page) {
  await page.evaluate(() => (document.activeElement as HTMLElement | null)?.blur())
  await page.mouse.move(0, 0)
  await expect(page.getByText('読込み中…').locator('visible=true')).toHaveCount(0)
  await expect(page.getByText('実行中…').locator('visible=true')).toHaveCount(0)
}

/** 複数の要素を囲む範囲(ページ内の座標)。 */
async function union(page: Page, locators: Locator[], pad = 0) {
  const boxes = await Promise.all(locators.map((l) => l.boundingBox()))
  const { x: sx, y: sy } = await page.evaluate(() => ({ x: window.scrollX, y: window.scrollY }))
  const found = boxes.map((b) => {
    if (!b) throw new Error('撮る範囲の要素が見つかりません')
    return b
  })
  const left = Math.min(...found.map((b) => b.x)) - pad
  const top = Math.min(...found.map((b) => b.y)) - pad
  const right = Math.max(...found.map((b) => b.x + b.width)) + pad
  const bottom = Math.max(...found.map((b) => b.y + b.height)) + pad
  return { x: left + sx, y: top + sy, width: right - left, height: bottom - top }
}

/** 画面全体。下の余白は残さない。 */
async function pageArea(page: Page) {
  const box = await union(page, [page.locator('main.main'), page.locator('aside.side')])
  return { x: 0, y: 0, width: 1200, height: box.y + box.height + 24 }
}

async function shot(page: Page, dir: string, name: string, clip?: { x: number; y: number; width: number; height: number }, style?: string) {
  mkdirSync(dir, { recursive: true })
  await settle(page)
  await page.screenshot({ path: path.join(dir, name), fullPage: true, animations: 'disabled', caret: 'hide', clip, style })
}

const docs = (page: Page, name: string, clip?: Parameters<typeof shot>[3]) => shot(page, DOCS_IMAGES, name, clip)
const demo = (page: Page, name: string, clip?: Parameters<typeof shot>[3]) => shot(page, DEMO_IMAGES, name, clip)

const STUBBED1 = 'toBeStubbed1(java.lang.Integer,java.lang.Integer)'

test.describe('文書用のキャプチャ', () => {
  test('呼出しとスタブ(console-invoke, console-stub)', async ({ page }) => {
    const stack = await startStack({})
    try {
      await pinDates(page, '**/sidedoor/v1/**')
      await page.goto(stack.consoleUrl)
      await selectTarget(page, SAMPLE, 'toBeInvoked1(long,long)')
      await setScript(page, '引数のスクリプト', '[3, 4]')
      await page.getByRole('button', { name: '実行' }).click()
      const result = page.getByRole('region', { name: '結果' })
      await expect(result).toContainText('戻り値')
      await expect(result).toContainText('7')
      await expect(page.getByRole('region', { name: '履歴' })).toContainText('toBeInvoked1(long,long)')
      await expect(page.getByRole('region', { name: 'スタブ一覧' })).toContainText('登録済みのスタブはありません。')
      await docs(page, 'console-invoke.png', await pageArea(page))

      await page.getByRole('tab', { name: 'スタブ' }).click()
      await selectTarget(page, SAMPLE, STUBBED1)
      await setScript(page, '戻り値のスクリプト', 'arg0 > 1000 ? 9999 : proceed()')
      await page.getByRole('button', { name: '登録' }).click()
      await expect(page.getByText('登録しました。')).toBeVisible()
      await expect(page.getByRole('region', { name: 'スタブ一覧' })).toContainText('toBeStubbed1(Integer,Integer)')
      await expect(page.getByRole('textbox', { name: '戻り値のスクリプト' })).toContainText('arg0 > 1000 ? 9999 : proceed()')
      await docs(page, 'console-stub.png', await pageArea(page))
    } finally {
      await stack.stop()
    }
  })

  test('記録・比較・スタブの用意・スタブ一覧と、注文の画面', async ({ page, context }) => {
    const stack = await startStack({})
    try {
      await pinDates(page, '**/sidedoor/v1/**')
      const shop = await context.newPage()
      await shop.clock.setFixedTime(BASE_TIME)
      await shop.route('**/api/**', rewrite)

      // 記録を始める。
      await page.goto(stack.consoleUrl)
      await page.getByRole('tab', { name: '記録' }).click()
      await page.getByRole('button', { name: '記録を始める' }).click()
      await expect(page.getByText('記録中', { exact: true })).toBeVisible()

      // 注文の画面から、同じ注文を2回送る。
      await shop.goto(stack.demoUrl)
      const results = shop.getByRole('region', { name: '結果' }).getByRole('listitem')
      const submit = shop.getByRole('button', { name: '注文する' })
      await expect(shop.locator('#order-no')).toHaveValue('A-001')
      await expect(shop.locator('#customer')).toHaveValue('C001')
      await expect(shop.locator('#product')).toHaveValue('P001')
      await expect(shop.locator('#quantity')).toHaveValue('1')
      await submit.click()
      await expect(results).toHaveCount(1)
      await expect(results.first()).toContainText('成功 201')
      await submit.click()
      await expect(results).toHaveCount(2)
      await expect(results.first()).toContainText('失敗 409')
      await expect(results.first()).toContainText('在庫が足りません')
      const shopArea = async () =>
        union(shop, [shop.locator('section[aria-labelledby="order-title"]'), shop.getByRole('region', { name: '結果' })], 8)
      // 注文の欄と結果の欄の高さが違うときに、下の欄が写らないようにする。
      const onlyOrder = '.main > section:not([aria-labelledby="order-title"]) { visibility: hidden }'
      await shot(shop, DEMO_IMAGES, 'shop-failed.png', await shopArea(), onlyOrder)

      // 記録の画面で、基準と比較先が自動で選ばれている。「比べる」のボタンまでを撮る。
      const items = page.getByRole('region', { name: '記録の一覧' }).getByRole('listitem')
      await expect(items).toHaveCount(2)
      await expect(items.nth(0)).toContainText('409')
      await expect(items.nth(0)).toContainText('OrderService#place("A-001", "C001", "P001", 1)')
      await expect(items.nth(1)).toContainText('201')
      await expect(page.getByText('基準 #1 と比較先 #2 を比べます。')).toBeVisible()
      await expect(items.nth(0)).toContainText('01/15 10:00:02.000')
      const compare = page.getByRole('button', { name: '比べる' })
      const card = page.locator('main.main')
      const recordsArea = async () => {
        const area = await union(page, [card])
        const button = await union(page, [compare])
        return { ...area, height: button.y + button.height + 16 - area.y }
      }
      await docs(page, 'console-records.png', await recordsArea())

      // 比べて、スタブの候補を見る。
      const compareNext = async (target: number, cause: string) => {
        await expect(page.getByText(`基準 #1 と比較先 #${target} を比べます。`)).toBeVisible()
        await compare.click()
        await expect(page.getByText(`基準 #1 と比較先 #${target} を比べました。`)).toBeVisible()
        await expect(candidate).toContainText(cause)
      }
      const candidate = page.getByRole('region', { name: 'スタブの候補' })
      const rollback = page.getByRole('region', { name: '更新を取り消す場所' })
      const prepare = candidate.getByRole('button', { name: /^基準と同じ結果のスタブを用意/ })
      const register = async () => {
        await page.getByRole('button', { name: '登録' }).click()
        await expect(page.getByText('登録しました。')).toBeVisible()
      }
      await compareNext(2, 'StockRepository#decrease(String,int)')
      await expect(rollback).toBeVisible()
      await expect(rollback).toContainText('OrderService#place(String,String,String,int)')
      await docs(page, 'console-comparison.png', await union(page, [candidate, rollback], 8))

      // スクリプトを用意する。右の列は写さない。
      await prepare.click()
      await expect(page.getByText('記録と同じ結果になることを確かめたスクリプトを入れました。')).toBeVisible()
      await expect(page.getByRole('textbox', { name: '戻り値のスクリプト' })).toContainText('arg0')
      await expect(page.getByText('スクリプトの形')).toBeVisible()
      await docs(page, 'console-recorded-script.png', await union(page, [card]))
      await register()

      // 残りの2つの原因も、候補のスタブで解消する。
      const causes = ['PaymentGateway#charge(String,BigDecimal)', 'OrderRepository#insert(Order)']
      for (const [i, cause] of causes.entries()) {
        await submit.click()
        await expect(results).toHaveCount(i + 3)
        await expect(results.first()).toContainText('失敗 409')
        await page.getByRole('tab', { name: '記録' }).click()
        await expect(items).toHaveCount(i + 3)
        await compareNext(i + 3, cause)
        await prepare.click()
        await expect(page.getByText('記録と同じ結果になることを確かめたスクリプトを入れました。')).toBeVisible()
        await register()
      }

      // 3つのスタブで、同じ注文が成功する。
      await submit.click()
      await expect(results).toHaveCount(5)
      await expect(results.first()).toContainText('成功 201')
      await expect(results.filter({ hasText: '失敗 409' })).toHaveCount(3)
      await expect(results.filter({ hasText: '成功 201' })).toHaveCount(2)
      await shot(shop, DEMO_IMAGES, 'shop-solved.png', await shopArea(), onlyOrder)

      // 別の注文を送ると、スタブは動くが、結果を差し替えるのは一部だけ。
      await shop.getByRole('button', { name: '新しい注文番号' }).click()
      await expect(shop.locator('#order-no')).toHaveValue('A-002')
      await shop.locator('#product').selectOption('P002')
      await submit.click()
      await expect(results).toHaveCount(6)
      await expect(results.first()).toContainText('注文 A-002')
      await expect(results.first()).toContainText('成功 201')
      const list = page.getByRole('region', { name: 'スタブ一覧' })
      const row = (name: string) => list.getByRole('listitem').filter({ hasText: name })
      await expect(list.getByRole('listitem')).toHaveCount(3)
      // A-002 は、A-001 の値を条件にしたスタブには当たらない(動いた回数だけが増える)。
      await expect(row('decrease(String,int)')).toContainText('4回動き、うち3回は結果を差し替えました')
      await expect(row('charge(String,BigDecimal)')).toContainText('3回動き、うち2回は結果を差し替えました')
      await expect(row('insert(Order)')).toContainText('2回動き、うち1回は結果を差し替えました')
      await docs(page, 'console-stub-list.png', await union(page, [list]))
    } finally {
      await stack.stop()
    }
  })
})
