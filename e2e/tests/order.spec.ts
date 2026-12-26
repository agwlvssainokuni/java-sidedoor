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

const SHOP = 'cherry.sidedoor.demo.shop'
const SHOP_STUBS = path.join(root, 'demo', 'shop-stubs')

test.describe('注文のシナリオ', () => {
  let stack: Stack
  test.beforeAll(async () => {
    stack = await startStack({ demoKey: 'order-key', consoleKey: 'order-key', cliKey: 'order-key' })
  })
  test.afterAll(async () => {
    await stack?.stop()
  })

  const send = (url: string, body: unknown) =>
    stack.demoFetch(url, {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify(body),
    })
  const post = async (url: string, body: unknown) => (await send(url, body)).status
  const order = (orderNo: string, productCode: string) =>
    post('/api/orders', { orderNo, customerId: 'C001', productCode, quantity: 1 })
  const ship = (orderNo: string) => post('/api/shipments', { orderNo })

  test('同じ注文の失敗の原因を、候補のスタブで1つずつ解消する', async ({ page }) => {
    await page.goto(stack.consoleUrl)
    await page.getByRole('tab', { name: '記録' }).click()
    await page.getByRole('button', { name: '記録を始める' }).click()
    await expect(page.getByText('記録中', { exact: true })).toBeVisible()
    expect(await order('E-001', 'P001')).toBe(201)

    const items = page.getByRole('region', { name: '記録の一覧' }).getByRole('listitem')
    const candidate = page.getByRole('region', { name: 'スタブの候補' })
    const causes = [
      'StockRepository#decrease(String,int)',
      'PaymentGateway#charge(String,BigDecimal)',
      'OrderRepository#insert(Order)',
    ]
    for (const [i, cause] of causes.entries()) {
      expect(await order('E-001', 'P001')).toBe(409)
      await page.getByRole('tab', { name: '記録' }).click()
      await expect(items).toHaveCount(i + 2)
      await expect(page.getByText(`基準 #1 と比較先 #${i + 2} を比べます。`)).toBeVisible()
      await page.getByRole('button', { name: '比べる' }).click()
      await expect(page.getByText(`基準 #1 と比較先 #${i + 2} を比べました。`)).toBeVisible()
      await expect(candidate).toContainText(cause)
      // SQL を含む長い例外でも、比べた結果の先頭とボタンが一緒に見える。
      const prepare = candidate.getByRole('button', { name: /^基準と同じ結果のスタブを用意/ })
      await expect(candidate.getByRole('heading', { name: 'スタブの候補' })).toBeInViewport({ ratio: 1 })
      await expect(prepare).toBeInViewport({ ratio: 1 })
      if (cause.includes('#insert')) {
        await expect(candidate).not.toContainText('SQL statement')
        await candidate.getByRole('button', { name: /全文を表示/ }).click()
        await expect(candidate).toContainText('SQL statement')
      }

      await prepare.click()
      await expect(page.getByText('記録と同じ結果になることを確かめたスクリプトを入れました。')).toBeVisible()
      await expect(page.getByText('続きとして読まれます')).toHaveCount(0)
      await page.getByRole('button', { name: '登録' }).click()
      await expect(page.getByText('登録しました。')).toBeVisible()
    }
    expect(await order('E-001', 'P001')).toBe(201)

    // スタブを残したまま別の注文を送っても、その注文として登録される。
    expect(await order('E-006', 'P002')).toBe(201)
    const other = await stack.demoFetch('/api/orders/E-006')
    expect(other.status).toBe(200)
    expect(await other.json()).toMatchObject({ orderNo: 'E-006', productCode: 'P002', paymentNo: 'PAY-E-006' })

    // スタブで差し替えた成功(#5)と、別の注文の成功(#8)があっても、同じ注文の本物の成功(#1)を基準に選ぶ。
    await page.getByRole('tab', { name: '記録' }).click()
    await stack.clearStubs()
    expect(await order('E-005', 'P002')).toBe(201)
    expect(await order('E-001', 'P001')).toBe(409)
    await expect(items).toHaveCount(9)
    await expect(items.first()).toContainText('OrderService#place("E-001", "C001", "P001", 1)')
    await expect(items.nth(4)).toContainText('スタブで差し替え')
    // スタブが動いても、元の処理の結果をそのまま返した注文(#6)と、スタブのない注文(#8)には、印を付けない。
    for (const i of [3, 1]) await expect(items.nth(i)).not.toContainText('スタブで差し替え')
    await expect(page.getByText('基準 #1 と比較先 #9 を比べます。')).toBeVisible()
  })

  test('2つの注文のスタブを、1つのメソッドにまとめられる', async ({ page }) => {
    await stack.clearStubs()
    await page.goto(stack.consoleUrl)
    await page.getByRole('tab', { name: '記録' }).click()
    await expect(page.getByText('記録中', { exact: true })).toBeVisible()
    const candidate = page.getByRole('region', { name: 'スタブの候補' })
    const editor = page.getByRole('textbox', { name: '戻り値のスクリプト' })
    const addTo = page.getByRole('radio', { name: '登録済みのスクリプトに書き足す' })
    for (const orderNo of ['F-001', 'F-002']) {
      expect(await order(orderNo, 'P002')).toBe(201)
      expect(await order(orderNo, 'P002')).toBe(409)
      await page.getByRole('tab', { name: '記録' }).click()
      await expect(page.getByRole('region', { name: '記録の一覧' }).getByRole('listitem').first()).toContainText(`409`)
      await expect(page.getByRole('region', { name: '記録の一覧' }).getByRole('listitem').first()).toContainText(`"${orderNo}"`)
      await page.getByRole('button', { name: '比べる' }).click()
      await expect(candidate).toContainText(`"${orderNo}"`)
      await candidate.getByRole('button', { name: /^基準と同じ結果のスタブを用意/ }).click()
      await expect(editor).toContainText(`if (arg0 === "${orderNo}"`)
      if (orderNo === 'F-001') await expect(addTo).toHaveCount(0)
      else await expect(addTo).toBeChecked()
      await page.getByRole('button', { name: '登録' }).click()
      await expect(page.getByText('登録しました。')).toBeVisible()
    }
    await expect(editor).toContainText('if (arg0 === "F-001"')

    // どちらの注文も、決済では失敗しなくなり、次の原因(注文番号の重複)に進む。
    for (const orderNo of ['F-001', 'F-002']) {
      const r = await send('/api/orders', { orderNo, customerId: 'C001', productCode: 'P002', quantity: 1 })
      expect(r.status).toBe(409)
      expect((await r.json()).detail).not.toContain('決済')
    }
  })

  test('取消しのスタブを当てた成功には、更新を取り消した印が付く。外部への作用は別に差し替える', async ({ page }) => {
    await stack.clearStubs()
    expect((await stack.demoFetch('/sidedoor/v1/records', { method: 'DELETE' })).status).toBe(200)
    expect((await stack.demoFetch('/sidedoor/v1/recording', {
      method: 'PUT',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({ enabled: true }),
    })).status).toBe(200)
    expect(await order('G-001', 'P002')).toBe(201)
    expect(await order('G-001', 'P002')).toBe(409)

    await page.goto(stack.consoleUrl)
    await page.getByRole('tab', { name: '記録' }).click()
    const first = page.getByRole('region', { name: '記録の一覧' }).getByRole('listitem').first()
    const candidate = page.getByRole('region', { name: 'スタブの候補' })
    await expect(first).toContainText('409')
    await page.getByRole('button', { name: '比べる' }).click()
    await page.getByRole('button', { name: /^取消しのスタブを用意/ }).click()
    // 登録する場面でも、外部への作用は取り消せないことが分かる。
    await expect(page.getByText('更新だけを取り消すスクリプトを入れました。')).toBeInViewport({ ratio: 1 })
    await expect(page.getByText('データベースの外への作用は取り消せないので、別に差し替えてください。「登録」を押すと効きます。')).toBeVisible()
    await page.getByRole('button', { name: '登録' }).click()
    await expect(page.getByText('登録しました。')).toBeVisible()

    // 1回目は成功と返るが、注文は残らない。
    expect(await order('G-002', 'P002')).toBe(201)
    expect((await stack.demoFetch('/api/orders/G-002')).status).toBe(404)
    await page.getByRole('tab', { name: '記録' }).click()
    const placed = page.getByRole('region', { name: '記録の一覧' }).getByRole('listitem').filter({ hasText: '"G-002"' }).filter({ hasText: 'place(' })
    await expect(placed.first()).toContainText('201')
    await expect(placed.first()).toContainText('更新を取り消し')
    await expect(placed.first()).not.toContainText('スタブで差し替え')

    // 決済は取り消されないので、2回目は失敗する。候補のとおりに差し替えると、何度でも送れる。
    expect(await order('G-002', 'P002')).toBe(409)
    await expect(placed).toHaveCount(2)
    await expect(placed.first()).toContainText('409')
    await expect(placed.first()).not.toContainText('更新を取り消し')
    await page.getByRole('button', { name: '比べる' }).click()
    await expect(candidate).toContainText('PaymentGateway#charge(String,BigDecimal)')
    await expect(candidate).toContainText('"G-002"')
    await candidate.getByRole('button', { name: /^基準と同じ結果のスタブを用意/ }).click()
    await page.getByRole('button', { name: '登録' }).click()
    await expect(page.getByText('登録しました。')).toBeVisible()
    for (let i = 0; i < 2; i++) expect(await order('G-002', 'P002')).toBe(201)
    await page.getByRole('tab', { name: '記録' }).click()
    await expect(placed).toHaveCount(4)
    await expect(placed.first()).toContainText('スタブで差し替え')
    await expect(placed.first()).toContainText('更新を取り消し')
    await stack.clearStubs()
  })

  test('スタブの値の誤りで失敗したとき、記録の内容の先頭で理由が分かる', async ({ page }) => {
    await stack.clearStubs()
    const target = new URLSearchParams({ className: `${SHOP}.external.PaymentGateway`, method: 'charge' })
    const stubbed = await stack.demoFetch(`/sidedoor/v1/stub?${target}`, {
      method: 'PUT',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({ script: "({paymentNo: 'T-1', orderNo: arg0, amount: arg1, paidAt: 'today'})" }),
    })
    expect(stubbed.status).toBe(200)
    expect((await stack.demoFetch('/sidedoor/v1/recording', {
      method: 'PUT',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({ enabled: true }),
    })).status).toBe(200)
    expect(await order('H-001', 'P002')).toBe(500)

    await page.goto(stack.consoleUrl)
    await page.getByRole('tab', { name: '記録' }).click()
    const first = page.getByRole('region', { name: '記録の一覧' }).getByRole('listitem').first()
    await expect(first).toContainText('"H-001"')
    await first.getByRole('button', { name: /^内容/ }).click()
    // クラス名が長く、理由は後ろにある。開く操作をしなくても読める。
    const reason = page.getByRole('region', { name: '記録の内容' }).getByText(/for value \[today\][\s\S]*\["paidAt"\]/)
    await expect(reason).toHaveCount(1)
    await expect(reason).toBeInViewport({ ratio: 1 })
    await stack.clearStubs()
  })

  test('別の注文を基準にしてスタブを用意すると、ほかの注文にも効くことを知らせる', async ({ page }) => {
    await stack.clearStubs()
    expect((await stack.demoFetch('/sidedoor/v1/records', { method: 'DELETE' })).status).toBe(200)
    expect((await stack.demoFetch('/sidedoor/v1/recording', {
      method: 'PUT',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({ enabled: true }),
    })).status).toBe(200)
    for (const [no, status] of [['J-001', 201], ['J-002', 201], ['J-002', 409]] as const) expect(await order(no, 'P002')).toBe(status)

    await page.goto(stack.consoleUrl)
    await page.getByRole('tab', { name: '記録' }).click()
    const items = page.getByRole('region', { name: '記録の一覧' }).getByRole('listitem')
    const candidate = page.getByRole('region', { name: 'スタブの候補' })
    const prepare = async (baseNo: string) => {
      await page.getByRole('button', { name: '比べる' }).click()
      await expect(candidate).toContainText('PaymentGateway#charge(String,BigDecimal)')
      await expect(candidate).toContainText(`"${baseNo}"`)
      await candidate.getByRole('button', { name: /^基準と同じ結果のスタブを用意/ }).click()
    }
    const notice = page.getByText('引数の違うリクエストと比べたので、値の違う引数を条件から外しています。')
    const editor = page.getByRole('textbox', { name: '戻り値のスクリプト' })

    // 自動で選んだ同じ注文どうしなら、注文番号が条件に残る。
    await expect(items).toHaveCount(3)
    await prepare('J-002')
    await expect(editor).toContainText('if (arg0 === "J-002"')
    await expect(page.getByText('記録と同じ引数のときだけこの結果を返し、')).toBeVisible()
    await expect(notice).toHaveCount(0)

    // 別の注文を基準に選ぶと、注文番号が条件から外れる。
    await page.getByRole('tab', { name: '記録' }).click()
    await items.filter({ hasText: '"J-001"' }).getByRole('radio', { name: /^基準にする/ }).check()
    await prepare('J-001')
    await expect(notice).toBeVisible()
    await expect(editor).not.toContainText('arg0 ===')
  })

  test('ログインのような呼出しが先に動いても、同じ注文の成功を基準に選ぶ', async ({ page }) => {
    await stack.clearStubs()
    expect((await stack.demoFetch('/sidedoor/v1/records', { method: 'DELETE' })).status).toBe(200)
    expect((await stack.demoFetch('/sidedoor/v1/recording', {
      method: 'PUT',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({ enabled: true }),
    })).status).toBe(200)
    // 操作する人は、どの注文でも同じ。
    for (const [orderNo, status] of [['K-001', 201], ['K-002', 201], ['K-001', 409]] as const) {
      expect((await stack.demoFetch('/api/orders', {
        method: 'POST',
        headers: { 'Content-Type': 'application/json', 'X-Staff-Id': 'S001' },
        body: JSON.stringify({ orderNo, customerId: 'C001', productCode: 'P002', quantity: 1 }),
      })).status).toBe(status)
    }

    await page.goto(stack.consoleUrl)
    await page.getByRole('tab', { name: '記録' }).click()
    const items = page.getByRole('region', { name: '記録の一覧' }).getByRole('listitem')
    await expect(items).toHaveCount(3)
    for (const [i, orderNo] of ['K-001', 'K-002', 'K-001'].entries()) {
      await expect(items.nth(i)).toContainText(`OrderService#place("${orderNo}", "C001", "P002", 1)`)
    }
    await expect(items.nth(0).getByRole('radio', { name: /^比較先にする/ })).toBeChecked()
    await expect(items.nth(2).getByRole('radio', { name: /^基準にする/ })).toBeChecked()
    await expect(page.getByText('引数の値が違います。')).toHaveCount(0)
    // 先に動いた呼出しも、記録には残る。
    await items.nth(0).getByRole('button', { name: /^内容/ }).click()
    await expect(page.getByRole('region', { name: '記録の内容' }).getByText(`${SHOP}.service.StaffService`)).toBeVisible()
  })

  test('スタブ一覧で、スタブが動いた回数が分かる', async ({ page }) => {
    await stack.clearStubs()
    for (const [className, script] of [['external.MailClient', 'undefined'], ['admin.ShopAdmin', '({customers: [], stocks: [], orders: []})']] as const) {
      const target = new URLSearchParams({ className: `${SHOP}.${className}`, method: className.endsWith('Admin') ? 'snapshot' : 'send' })
      const stubbed = await stack.demoFetch(`/sidedoor/v1/stub?${target}`, {
        method: 'PUT',
        headers: { 'Content-Type': 'application/json' },
        body: JSON.stringify({ script }),
      })
      expect(stubbed.status).toBe(200)
    }
    await page.goto(stack.consoleUrl)
    const list = page.getByRole('region', { name: 'スタブ一覧' })
    const row = (name: string) => list.getByRole('listitem').filter({ hasText: name })
    await expect(row('send(String,String)')).toContainText('まだ動いていません')
    expect(await order('L-001', 'P002')).toBe(201)
    expect((await stack.demoFetch('/api/shop')).status).toBe(200)
    await expect(row('send(String,String)')).toContainText('1回動き、結果を差し替えました', { timeout: 10_000 })
    // アスペクトの範囲の外なので、呼ばれても動かない。
    await expect(row('snapshot()')).toContainText('まだ動いていません')
    await stack.clearStubs()
  })

  test('TransactionTemplate で更新する処理でも、取消しのスタブを用意して何度でも送り直せる', async ({ page }) => {
    const cancel = (orderNo: string) => post(`/api/orders/${orderNo}/cancellation`, undefined)
    await stack.clearStubs()
    for (const orderNo of ['N-001', 'N-002']) expect(await order(orderNo, 'P002')).toBe(201)
    expect((await stack.demoFetch('/sidedoor/v1/records', { method: 'DELETE' })).status).toBe(200)
    expect((await stack.demoFetch('/sidedoor/v1/recording', {
      method: 'PUT',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({ enabled: true }),
    })).status).toBe(200)
    expect(await cancel('N-001')).toBe(200)
    expect(await cancel('N-001')).toBe(409)

    await page.goto(stack.consoleUrl)
    const items = page.getByRole('region', { name: '記録の一覧' }).getByRole('listitem')
    const candidate = page.getByRole('region', { name: 'スタブの候補' })
    const points = page.getByRole('region', { name: '更新を取り消す場所' })
    const editor = page.getByRole('textbox', { name: '戻り値のスクリプト' })
    await page.getByRole('tab', { name: '記録' }).click()
    await page.getByRole('button', { name: '比べる' }).click()
    await expect(candidate).toContainText('OrderRepository#findByOrderNo(String)')
    await expect(points.getByRole('listitem')).toHaveCount(1)
    await points.getByRole('button', { name: '取消しのスタブを用意: CancellationService#cancel(String)' }).click()
    await expect(editor).toContainText('new Template(manager).execute(tx => {')
    await expect(page.getByText('メソッドの中で始まるトランザクションを、外側の1つにまとめて取り消します。')).toBeInViewport()
    await page.getByRole('button', { name: '登録' }).click()
    await expect(page.getByText('登録しました。')).toBeVisible()

    // 注文は取り消されないが、返金は外への作用なので、2回目は失敗する。
    expect(await cancel('N-002')).toBe(200)
    expect((await (await stack.demoFetch('/api/orders/N-002')).json()).status).toBe('ACCEPTED')
    expect(await cancel('N-002')).toBe(409)
    await page.getByRole('tab', { name: '記録' }).click()
    await expect(items.first()).toContainText('409')
    await expect(items.filter({ hasText: '更新を取り消し' })).toHaveCount(1)
    await page.getByRole('button', { name: '比べる' }).click()
    await expect(candidate).toContainText('PaymentGateway#refund(String)')
    await candidate.getByRole('button', { name: /^基準と同じ結果のスタブを用意/ }).click()
    await page.getByRole('button', { name: '登録' }).click()
    await expect(page.getByText('登録しました。')).toBeVisible()
    for (let i = 0; i < 2; i++) expect(await cancel('N-002')).toBe(200)
    expect((await (await stack.demoFetch('/api/orders/N-002')).json()).status).toBe('ACCEPTED')
  })

  test('失敗を結果の型で返す処理でも、記録と同じ結果のスタブを用意できる', async ({ page }) => {
    const review = (customerId: string) => post('/api/reviews', { customerId, productCode: 'P002', rating: 4 })
    await stack.clearStubs()
    expect((await stack.demoFetch('/sidedoor/v1/records', { method: 'DELETE' })).status).toBe(200)
    expect((await stack.demoFetch('/sidedoor/v1/recording', {
      method: 'PUT',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({ enabled: true }),
    })).status).toBe(200)
    expect(await review('C001')).toBe(201)
    expect(await review('C001')).toBe(409)

    await page.goto(stack.consoleUrl)
    await page.getByRole('tab', { name: '記録' }).click()
    await page.getByRole('button', { name: '比べる' }).click()
    const candidate = page.getByRole('region', { name: 'スタブの候補' })
    await expect(candidate).toContainText('ReviewRepository#insert(Review)')
    await expect(candidate).toContainText('戻り値の型が違う')
    await candidate.getByRole('button', { name: /^基準と同じ結果のスタブを用意/ }).click()
    await expect(page.getByRole('textbox', { name: '戻り値のスクリプト' })).toContainText('return make("cherry.sidedoor.demo.shop.repository.ReviewResult$Posted"')
    await expect(page.getByText('記録と同じ結果になることを確かめたスクリプトを入れました。')).toBeVisible()
    await page.getByRole('button', { name: '登録' }).click()
    await expect(page.getByText('登録しました。')).toBeVisible()
    for (let i = 0; i < 2; i++) expect(await review('C001')).toBe(201)
    // 別の顧客の評価は、本当に登録される。
    expect(await review('C002')).toBe(201)
    expect(await review('C002')).toBe(409)
    await stack.clearStubs()
  })

  test('スタブの値が基準と違うために失敗したら、候補にそのことを示す', async ({ page }) => {
    await stack.clearStubs()
    expect(await order('P-001', 'P002')).toBe(201)
    expect((await stack.demoFetch('/sidedoor/v1/records', { method: 'DELETE' })).status).toBe(200)
    expect((await stack.demoFetch('/sidedoor/v1/recording', {
      method: 'PUT',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({ enabled: true }),
    })).status).toBe(200)
    expect(await ship('P-001')).toBe(201)
    // 状態を戻し忘れたスタブ。
    const target = new URLSearchParams({ className: `${SHOP}.repository.OrderRepository`, method: 'findByOrderNo' })
    expect((await stack.demoFetch(`/sidedoor/v1/stub?${target}`, {
      method: 'PUT',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({ script: "({orderNo: arg0, customerId: 'C001', productCode: 'P002', quantity: 1, amount: 800, status: 'SHIPPED', paymentNo: 'x', orderedAt: '2026-01-02T03:04:05'})" }),
    })).status).toBe(200)
    expect(await ship('P-001')).toBe(409)

    await page.goto(stack.consoleUrl)
    await page.getByRole('tab', { name: '記録' }).click()
    await page.getByRole('button', { name: '比べる' }).click()
    const candidate = page.getByRole('region', { name: 'スタブの候補' })
    await expect(candidate).toContainText('OrderRepository#findByOrderNo(String)')
    await expect(candidate).toContainText('スタブで差し替え')
    await expect(candidate).toContainText('比較先の結果は、スタブの値です。')
    await stack.clearStubs()
  })

  test('当てる場所を変えても、同じ注文を送り直せる', async () => {
    const put = async (dir: string) => {
      await stack.clearStubs()
      expect((await stack.runCli(['stub', 'put', path.join(SHOP_STUBS, dir)])).code).toBe(0)
    }
    await stack.clearStubs()
    expect(await order('E-002', 'P002')).toBe(201)
    expect(await order('E-002', 'P002')).toBe(409)
    for (const dir of ['leaf', 'service']) {
      await put(dir)
      expect(await order('E-002', 'P002')).toBe(201)
    }

    // 更新を取り消すので、初めての注文を何度送っても成功し、データベースには残らない。
    await put('rollback')
    for (let i = 0; i < 3; i++) expect(await order('E-003', 'P002')).toBe(201)
    expect((await stack.demoFetch('/api/orders/E-003')).status).toBe(404)
    // 決済も動かしていないので、スタブを外せば、同じ番号で本当に注文できる。
    await stack.clearStubs()
    expect(await order('E-003', 'P002')).toBe(201)
    expect((await stack.demoFetch('/api/orders/E-003')).status).toBe(200)
  })

  test('出荷では、例外を投げたサービスでなく、原因になった末端が候補になる', async ({ page }) => {
    await stack.clearStubs()
    expect(await order('E-004', 'P002')).toBe(201)
    await page.goto(stack.consoleUrl)
    await page.getByRole('tab', { name: '記録' }).click()
    await expect(page.getByText('記録中', { exact: true })).toBeVisible()
    expect(await ship('E-004')).toBe(201)
    expect(await ship('E-004')).toBe(409)

    await expect(page.getByRole('region', { name: '記録の一覧' }).getByRole('listitem').first()).toContainText('/api/shipments')
    await expect(page.getByText(/^基準 #\d+ と比較先 #\d+ を比べます。$/)).toBeVisible()
    await page.getByRole('button', { name: '比べる' }).click()
    const candidate = page.getByRole('region', { name: 'スタブの候補' })
    await expect(candidate).toContainText('OrderRepository#findByOrderNo(String)')
    await candidate.getByRole('button', { name: /^基準と同じ結果のスタブを用意/ }).click()
    await expect(page.getByLabel('クラス')).toHaveValue(`${SHOP}.repository.OrderRepository`)
    // 戻り値は、総称型の中まで示す。
    await expect(page.getByLabel('メソッド').locator('option:checked')).toHaveText('findByOrderNo(String) → Optional<Order>')
    // 長いスクリプトでも、「登録」と、形の切替えが画面の中にある。
    await expect(page.getByRole('button', { name: '登録' })).toBeInViewport({ ratio: 1 })
    await expect(page.getByRole('radio', { name: 'いつも返す' })).toBeInViewport({ ratio: 1 })
    await page.getByRole('button', { name: '登録' }).click()
    await expect(page.getByText('登録しました。')).toBeVisible()
    // 注文の状態の確認は通り、次は配送業者への二重の依頼で失敗する。
    expect(await ship('E-004')).toBe(409)
    await page.getByRole('tab', { name: '記録' }).click()
    await expect(page.getByRole('region', { name: '記録の一覧' }).getByRole('listitem').first()).toContainText('409')
    await page.getByRole('button', { name: '比べる' }).click()
    await expect(candidate).toContainText('CarrierClient#book(String,String)')
    await candidate.getByRole('button', { name: /^基準と同じ結果のスタブを用意/ }).click()
    await expect(page.getByLabel('クラス')).toHaveValue(`${SHOP}.external.CarrierClient`)
    await page.getByRole('button', { name: '登録' }).click()
    await expect(page.getByText('登録しました。')).toBeVisible()
    expect(await ship('E-004')).toBe(201)

    // スタブを残したまま別の注文を出荷しても、その注文の内容になる。
    expect(await order('E-007', 'P002')).toBe(201)
    const other = await send('/api/shipments', { orderNo: 'E-007' })
    expect(other.status).toBe(201)
    expect(await other.json()).toMatchObject({ orderNo: 'E-007', trackingNo: 'TRK-E-007' })
  })
})
