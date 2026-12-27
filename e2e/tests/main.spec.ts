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

import { execFileSync } from 'node:child_process'
import { mkdirSync, readFileSync, writeFileSync } from 'node:fs'
import path from 'node:path'
import { expect, test } from '../helpers/fixtures'
import { root, startStack, type Stack } from '../helpers/stack'
import { EXPECTED_SECURITY_HEADERS, SAMPLE, register, securityHeaders, selectTarget, setScript } from '../helpers/ui'

/** JDK の jar コマンド(ubuntu・macOS のどちらでも使える)。 */
const jarCommand = () => (process.env.JAVA_HOME ? path.join(process.env.JAVA_HOME, 'bin', 'jar') : 'jar')

const INT_STUB = 'toBeStubbed1(java.lang.Integer,java.lang.Integer)'
const STUBBED1_URL = '/api/sample/stubbed1/int?p1=1030&p2=204'

// 主要なシナリオを、共有キーなし・全員同じ共有キーの両方で実行する。
for (const keyed of [false, true]) {
  test.describe(`主要シナリオ(共有キー${keyed ? 'あり' : 'なし'})`, () => {
    let stack: Stack

    test.beforeAll(async () => {
      const key = keyed ? 'shared-secret' : undefined
      stack = await startStack({ demoKey: key, consoleKey: key, cliKey: key })
    })
    test.afterAll(async () => {
      await stack?.stop()
    })
    test.beforeEach(async () => {
      await stack.clearStubs()
    })

    const viaConsole = (p: string, init: RequestInit = {}) => fetch(stack.consoleUrl + p, init)
    const stubbed1 = async () => (await stack.demoFetch(STUBBED1_URL)).text()

    test('console 経由と demo 直接で beans の結果が同じ', async () => {
      const p = `/sidedoor/v1/beans?className=${SAMPLE}`
      const direct = await stack.demoFetch(p)
      const proxied = await viaConsole(p)
      expect(direct.status).toBe(200)
      expect(proxied.status).toBe(200)
      const body = await direct.json()
      expect(body.beans.length).toBeGreaterThan(0)
      expect(await proxied.json()).toEqual(body)
    })

    test('画面: core と Web コンソールの版が同じで、注意は出ない', async ({ page }) => {
      const { version } = await (await stack.demoFetch('/sidedoor/v1/stubs')).json()
      // 版は jar のマニフェストから取る。決め打ちにしないが、分かってはいる。
      expect(version).toBeTruthy()
      // 注意は、スタブ一覧の応答から求めるので、その応答が届いてから確かめる。
      const listed = page.waitForResponse((r) => r.url().includes('/sidedoor/v1/stubs') && r.ok())
      await page.goto(stack.consoleUrl)
      await expect(page.getByText(`版: ${version}`)).toBeVisible()
      await listed
      await expect(page.getByText('同じ版にそろえてください。')).toBeHidden()
    })

    test('静的・中継のいずれの応答にもセキュリティヘッダがある', async () => {
      for (const p of ['/', `/sidedoor/v1/beans?className=${SAMPLE}`]) {
        const r = await viaConsole(p)
        expect(r.status).toBe(200)
        expect(securityHeaders(r)).toEqual(EXPECTED_SECURITY_HEADERS)
      }
    })

    test('console 経由で toBeInvoked1 を [3, 4] で呼ぶと 7', async () => {
      const r = await viaConsole('/sidedoor/v1/invocations', {
        method: 'POST',
        headers: { 'Content-Type': 'application/json' },
        body: JSON.stringify({ className: SAMPLE, method: 'toBeInvoked1', script: '[3, 4]' }),
      })
      expect(r.status).toBe(200)
      const body = await r.json()
      expect(body.outcome).toBe('RETURNED')
      expect(body.value).toBe(7)
    })

    test('画面: 呼出しの結果が表示される', async ({ page }) => {
      await page.goto(stack.consoleUrl)
      await selectTarget(page, SAMPLE, 'toBeInvoked1(long,long)')
      await setScript(page, '引数のスクリプト', '[3, 4]')
      await page.getByRole('button', { name: '実行' }).click()
      await expect(page.getByRole('region', { name: '結果' })).toContainText('7')
      await expect(page.getByRole('region', { name: '結果' })).toContainText('戻り値')
    })

    test('画面: クラス名を打つだけで、Enter も欄の移動もなしにメソッドを選べる', async ({ page }) => {
      await page.goto(stack.consoleUrl)
      const input = page.getByLabel('クラス')
      const option = (method: string) => page.getByLabel('メソッド').locator(`option[value="${method}"]`)
      // Bean の一覧にないクラスでも同じ。
      await input.pressSequentially(`${SAMPLE}$Dto1`)
      await expect(option('val1()')).toBeAttached()
      await expect(input).toBeFocused()

      await input.fill(SAMPLE)
      await expect(option('toBeInvoked1(long,long)')).toBeAttached()
      await expect(input).toBeFocused()
      await page.getByLabel('メソッド').selectOption('toBeInvoked1(long,long)')
      await setScript(page, '引数のスクリプト', '[3, 4]')
      await page.getByRole('button', { name: '実行' }).click()
      await expect(page.getByRole('region', { name: '結果' })).toContainText('7')
    })

    test('画面: クラス名が途中のときは、選んだメソッドを残し、エラーにしない', async ({ page }) => {
      await page.goto(stack.consoleUrl)
      await selectTarget(page, SAMPLE, 'toBeInvoked1(long,long)')
      const input = page.getByLabel('クラス')
      const run = page.getByRole('button', { name: '実行' })
      await expect(run).toHaveAttribute('aria-disabled', 'false')

      await input.press('End')
      await input.press('Backspace')
      await expect(page.getByText('このクラスは見つかりません。')).toBeVisible()
      await expect(page.getByText('CLASS_NOT_FOUND')).toBeHidden()
      await expect(run).toHaveAttribute('aria-disabled', 'true')

      await input.pressSequentially('e')
      await expect(page.getByText('このクラスは見つかりません。')).toBeHidden()
      await expect(run).toHaveAttribute('aria-disabled', 'false')
      await expect(page.getByLabel('メソッド')).toHaveValue('toBeInvoked1(long,long)')
    })

    test('画面: 例外は原因とともに表示される', async ({ page }) => {
      await page.goto(stack.consoleUrl)
      await selectTarget(page, SAMPLE, 'toBeInvoked7(java.lang.String)')
      await setScript(page, '引数のスクリプト', "['boom-message']")
      await page.getByRole('button', { name: '実行' }).click()
      const result = page.getByRole('region', { name: '結果' })
      await expect(result).toContainText('例外')
      await expect(result).toContainText('java.lang.IllegalStateException')
      await expect(result).toContainText('boom-message')
      await expect(result).toContainText('原因')
    })

    test('画面: ノートパソコンの高さの画面でも、例外の原因までスクロールせずに見える', async ({ page }) => {
      await page.setViewportSize({ width: 1360, height: 700 })
      await page.goto(stack.consoleUrl)
      await selectTarget(page, SAMPLE, 'toBeInvoked7(java.lang.String)')
      await setScript(page, '引数のスクリプト', "['boom-message']")
      await page.getByRole('button', { name: '実行' }).click()
      const result = page.getByRole('region', { name: '結果' })
      await expect(result.getByText('原因: boom-message')).toBeInViewport({ ratio: 1 })
      await expect(result.getByText('java.lang.IllegalStateException')).toBeInViewport({ ratio: 1 })
    })

    test('画面: 大きな long が精度を落とさず表示される', async ({ page }) => {
      await page.goto(stack.consoleUrl)
      await selectTarget(page, SAMPLE, 'toBeInvoked1(long,long)')
      await setScript(page, '引数のスクリプト', '[9007199254740992n, 1]')
      await page.getByRole('button', { name: '実行' }).click()
      await expect(page.getByRole('region', { name: '結果' })).toContainText('9007199254740993')
    })

    test('画面: オブジェクトリテラルで record の引数を渡せる', async ({ page }) => {
      await page.goto(stack.consoleUrl)
      await selectTarget(page, SAMPLE, 'toBeInvoked4(cherry.sidedoor.demo.SampleService$Dto1,cherry.sidedoor.demo.SampleService$Dto1)')
      await setScript(page, '引数のスクリプト', '[{val1: 1, val2: 2}, {val1: 3, val2: 4}]')
      await page.getByRole('button', { name: '実行' }).click()
      const result = page.getByRole('region', { name: '結果' })
      await expect(result).toContainText(/"val1"\s*:\s*4/)
      await expect(result).toContainText(/"val2"\s*:\s*6/)
    })

    test('画面: スタブの登録と解除が対象アプリに反映される', async ({ page }) => {
      expect(await stubbed1()).toBe('1234')
      await page.goto(stack.consoleUrl)
      await selectTarget(page, SAMPLE, INT_STUB)
      await page.getByRole('tab', { name: 'スタブ' }).click()
      await setScript(page, '戻り値のスクリプト', '9999')
      await register(page)
      expect(await stubbed1()).toBe('9999')
      await page.getByRole('button', { name: '解除', exact: true }).click()
      await expect(page.getByText('解除しました。')).toBeVisible()
      expect(await stubbed1()).toBe('1234')
    })

    test('画面: アスペクトの範囲の外のメソッドに登録すると、効かない見込みと理由を示す', async ({ page }) => {
      await page.goto(stack.consoleUrl)
      await selectTarget(page, 'cherry.sidedoor.demo.shop.web.StockController', 'find(java.lang.String)')
      await page.getByRole('tab', { name: 'スタブ' }).click()
      await setScript(page, '戻り値のスクリプト', 'null')
      await page.getByRole('button', { name: '登録', exact: true }).click()
      const reason = 'アスペクトの範囲に入っていません。スタブを動かすアスペクトがあるかと、そのポイントカットを確かめてください'
      await expect(page.getByText(`登録しましたが、効かない見込みです。${reason}`)).toBeVisible()
      await expect(page.getByRole('region', { name: 'スタブ一覧' }).getByRole('listitem')).toContainText(`まだ動いていません効かない見込み: ${reason}`)
    })

    test('画面: 一覧から選んで反映し、全解除できる', async ({ page }) => {
      await stack.putStub(SAMPLE, INT_STUB, '9999')
      expect(await stubbed1()).toBe('9999')
      await page.goto(stack.consoleUrl)
      const list = page.getByRole('region', { name: 'スタブ一覧' })
      await list.getByRole('button', { name: /toBeStubbed1\(Integer,Integer\)/ }).first().click()
      await expect(page.getByRole('tab', { name: 'スタブ' })).toHaveAttribute('aria-selected', 'true')
      await expect(page.getByRole('textbox', { name: '戻り値のスクリプト' })).toHaveText('9999')
      await expect(page.getByLabel('メソッド')).toHaveValue(INT_STUB)
      await expect(page.getByLabel('クラス')).toHaveValue(SAMPLE)

      await list.getByRole('button', { name: '全解除' }).click()
      await page.getByRole('button', { name: 'すべて解除する' }).click()
      await expect(page.getByText('1 件のスタブを解除しました。')).toBeVisible()
      expect(await stubbed1()).toBe('1234')
      await expect(list.getByText('登録済みのスタブはありません。')).toBeVisible()
    })

    test('画面: 名前を付けて2つ登録すると、名前の順に proceed() でつながり、1つだけ解除できる', async ({ page }) => {
      await page.goto(stack.consoleUrl)
      await selectTarget(page, SAMPLE, INT_STUB)
      await page.getByRole('tab', { name: 'スタブ' }).click()
      const name = page.getByRole('textbox', { name: 'スタブの名前' })
      const panel = page.getByRole('tabpanel', { name: 'スタブ' })
      const list = page.getByRole('region', { name: 'スタブ一覧' })
      // 後ろのものから登録しても、名前の順に動く。
      for (const [n, script] of [['', 'proceed() + 1'], ['b', 'proceed() * 10'], ['a', 'arg0 === 1030 ? proceed() + 5 : -1']]) {
        await name.fill(n)
        await expect(panel.getByText('この対象のスタブは登録されていません。')).toBeVisible()
        await setScript(page, '戻り値のスクリプト', script)
        await register(page)
      }
      expect(await stubbed1()).toBe(String((1234 + 1) * 10 + 5))
      const items = list.getByRole('listitem')
      await expect(items).toHaveCount(3)
      for (const [i, text] of ['1 toBeStubbed1(Integer,Integer)@a', '2 toBeStubbed1(Integer,Integer)@b', '3 toBeStubbed1(Integer,Integer)'].entries()) {
        await expect(items.nth(i)).toContainText(text)
      }

      await list.getByRole('button', { name: /^解除: .*@b$/ }).click()
      await expect(page.getByText('toBeStubbed1(Integer,Integer)@b を解除しました。')).toBeVisible()
      expect(await stubbed1()).toBe(String(1234 + 1 + 5))

      // 一覧から選ぶと、その名前のスタブが入る。
      await items.first().getByRole('button').first().click()
      await expect(name).toHaveValue('a')
      await expect(page.getByRole('textbox', { name: '戻り値のスクリプト' })).toContainText('proceed() + 5')
      const [download] = await Promise.all([
        page.waitForEvent('download'),
        panel.getByRole('button', { name: '保存' }).click(),
      ])
      expect(download.suggestedFilename()).toBe('toBeStubbed1(Integer,Integer)@a.js')

      await name.fill('a/b')
      await page.getByRole('button', { name: '登録' }).click()
      await expect(panel.getByText('スタブの名前が正しくありません: a/b')).toBeVisible()
      await expect(items).toHaveCount(2)
    })

    test('画面: CLI で登録・解除したスタブが、再読込みなしで一覧と登録状況に現れる', async ({ page }) => {
      await page.goto(stack.consoleUrl)
      await selectTarget(page, SAMPLE, INT_STUB)
      await page.getByRole('tab', { name: 'スタブ' }).click()
      const list = page.getByRole('region', { name: 'スタブ一覧' })
      const panel = page.getByRole('tabpanel', { name: 'スタブ' })
      await expect(list.getByText('登録済みのスタブはありません。')).toBeVisible()
      await expect(panel.getByText('この対象のスタブは登録されていません。')).toBeVisible()

      expect((await stack.runCli(['stub', 'put', path.join(root, 'demo', 'stub-samples')])).code).toBe(0)
      await expect(list.getByRole('listitem')).toHaveCount(3, { timeout: 10_000 })
      await expect(panel.getByText('登録済み', { exact: true })).toBeVisible()

      expect((await stack.runCli(['stub', 'clear'])).code).toBe(0)
      await expect(list.getByText('登録済みのスタブはありません。')).toBeVisible({ timeout: 10_000 })
      await expect(panel.getByText('この対象のスタブは登録されていません。')).toBeVisible()
    })

    test('画面: 書いている間にほかで登録し直されたら、上書きすることを知らせる', async ({ page }) => {
      await page.goto(stack.consoleUrl)
      await selectTarget(page, SAMPLE, INT_STUB)
      await page.getByRole('tab', { name: 'スタブ' }).click()
      const panel = page.getByRole('tabpanel', { name: 'スタブ' })
      const notice = panel.getByText('ほかで登録内容が変わりました。このまま登録すると上書きします。')
      await setScript(page, '戻り値のスクリプト', '1')
      await page.getByRole('button', { name: '登録' }).click()
      await expect(panel.getByText('登録しました。')).toBeVisible()
      await setScript(page, '戻り値のスクリプト', '2')
      await expect(panel.getByText('エディタの内容と異なります。')).toBeVisible()
      await expect(notice).toHaveCount(0)

      expect((await stack.runCli(['stub', 'put', path.join(root, 'demo', 'stub-samples')])).code).toBe(0)
      await expect(notice).toBeVisible({ timeout: 10_000 })
      await expect(page.getByRole('textbox', { name: '戻り値のスクリプト' })).toHaveText('2')
      await page.getByRole('button', { name: '登録' }).click()
      await expect(panel.getByText('登録しました。')).toBeVisible()
      await expect(notice).toHaveCount(0)
      expect(await stubbed1()).toBe('2')
    })

    test('画面: 例外を投げるスタブを登録でき、呼び出すと例外が表示される', async ({ page }) => {
      await page.goto(stack.consoleUrl)
      await selectTarget(page, SAMPLE, INT_STUB)
      await page.getByRole('tab', { name: 'スタブ' }).click()
      await setScript(page, '戻り値のスクリプト', "throw new (Java.type('java.lang.IllegalArgumentException'))('stub-boom')")
      await register(page)

      await page.getByRole('tab', { name: '呼出し' }).click()
      await setScript(page, '引数のスクリプト', '[1, 2]')
      await page.getByRole('button', { name: '実行' }).click()
      const result = page.getByRole('region', { name: '結果' })
      await expect(result).toContainText('例外')
      await expect(result).toContainText('java.lang.IllegalArgumentException')
      await expect(result).toContainText('stub-boom')
    })

    test('画面: 行末の ; の付け忘れを知らせ、付けると消えて、意図どおりに動く', async ({ page }) => {
      await page.goto(stack.consoleUrl)
      await selectTarget(page, SAMPLE, 'toBeInvoked1(long,long)')
      const notice = page.getByText('2行目は「[」で始まるので、1行目の続きとして読まれます。')
      await setScript(page, '引数のスクリプト', 'const a = 5\n[a, 6]')
      await expect(notice).toBeVisible()
      await setScript(page, '引数のスクリプト', 'const a = 5;\n[a, 6]')
      await expect(notice).toHaveCount(0)
      await page.getByRole('button', { name: '実行' }).click()
      await expect(page.getByRole('region', { name: '結果' })).toContainText('11')
    })

    test('画面と CLI: スタブが失敗した理由と、先に動くスタブに隠れていることが、一覧で分かる', async ({ page }) => {
      await stack.putStub(SAMPLE, INT_STUB, 'if (arg0 < 0) 1')
      expect((await stack.demoFetch(STUBBED1_URL)).status).toBe(500)
      await page.goto(stack.consoleUrl)
      const items = page.getByRole('region', { name: 'スタブ一覧' }).getByRole('listitem')
      await expect(items).toContainText('1回動き、失敗しました')
      const failure = items.getByText('最後の失敗: スクリプトが値を返していません。')
      await expect(failure).toBeVisible()
      // 誤りの色が、一覧の補足の色に負けない。
      expect(await failure.evaluate((e) => getComputedStyle(e).color)).not.toBe(
        await items.getByText('1回動き、失敗しました').evaluate((e) => getComputedStyle(e).color))
      expect((await stack.runCli(['stub', 'list'])).stdout).toContain('  runs=1 replaced=0 failed=1 skipped=0\n  failure: スクリプトが値を返していません。')

      const dir = test.info().outputPath('first')
      mkdirSync(path.join(dir, SAMPLE), { recursive: true })
      writeFileSync(path.join(dir, SAMPLE, 'toBeStubbed1(Integer,Integer)@a.js'), '7')
      await stack.putStub(SAMPLE, INT_STUB, '9999')
      expect((await stack.runCli(['stub', 'put', dir])).code).toBe(0)
      expect(await stubbed1()).toBe('7')
      await expect(items.nth(1)).toContainText('まだ動いていません。先に動くスタブが結果を返しています', { timeout: 10_000 })
    })

    test('画面: 構文の誤りの場所を、改行を保って1回だけ示す', async ({ page }) => {
      await page.goto(stack.consoleUrl)
      await selectTarget(page, SAMPLE, 'toBeInvoked1(long,long)')
      await setScript(page, '引数のスクリプト', '[5, 6')
      await page.getByRole('button', { name: '実行' }).click()
      const result = page.getByRole('region', { name: '結果' })
      await expect(result).toContainText('SCRIPT_ERROR')
      await expect(result.getByText('SyntaxError')).toHaveCount(1)
      expect(await result.locator('.failure-message').innerText()).toMatch(/^SyntaxError: .*\n\[5, 6\n +\^$/)
    })

    test('画面: 失敗した呼出しの履歴に印が付き、再読込み後も残る', async ({ page }) => {
      await page.goto(stack.consoleUrl)
      await selectTarget(page, SAMPLE, 'toBeInvoked1(long,long)')
      const rows = page.getByRole('region', { name: '履歴' }).getByRole('listitem')
      for (const script of ['[5, x]', '[5, 6]']) {
        await setScript(page, '引数のスクリプト', script)
        await page.getByRole('button', { name: '実行' }).click()
        await expect(page.getByRole('region', { name: '結果' })).toContainText(script === '[5, 6]' ? '11' : 'SCRIPT_ERROR')
      }
      const check = async () => {
        await expect(rows).toHaveCount(2)
        await expect(rows.nth(0)).toContainText('[5, 6]')
        await expect(rows.nth(0)).not.toContainText('エラー')
        await expect(rows.nth(1)).toContainText('[5, x]')
        await expect(rows.nth(1)).toContainText('エラー')
      }
      await check()
      await page.reload()
      await check()
    })

    test('画面: 履歴が再読込み後も残り、選ぶと反映される', async ({ page }) => {
      await page.goto(stack.consoleUrl)
      await selectTarget(page, SAMPLE, 'toBeInvoked1(long,long)')
      await setScript(page, '引数のスクリプト', '[5, 6]')
      await page.getByRole('button', { name: '実行' }).click()
      await expect(page.getByRole('region', { name: '結果' })).toContainText('11')

      await page.reload()
      const history = page.getByRole('region', { name: '履歴' })
      await expect(history.getByRole('button', { name: /toBeInvoked1/ })).toHaveCount(1)
      await expect(history.getByText('[5, 6]')).toBeVisible()
      await history.getByRole('button', { name: /toBeInvoked1/ }).click()
      await expect(page.getByLabel('クラス')).toHaveValue(SAMPLE)
      await expect(page.getByLabel('メソッド')).toHaveValue('toBeInvoked1(long,long)')
      await expect(page.getByRole('textbox', { name: '引数のスクリプト' })).toHaveText('[5, 6]')
    })

    test('画面: 保存したファイルが規約どおりで、CLI で実行できる', async ({ page }) => {
      await page.goto(stack.consoleUrl)
      await selectTarget(page, SAMPLE, 'toBeInvoked1(long,long)')
      await page.getByLabel('Bean').selectOption('sampleService')
      await setScript(page, '引数のスクリプト', '[3, 4]')
      const [download] = await Promise.all([
        page.waitForEvent('download'),
        page.getByRole('button', { name: '保存' }).click(),
      ])
      // ファイル名は shortMethod + .js
      expect(download.suggestedFilename()).toBe('toBeInvoked1(long,long).js')
      const dir = test.info().outputPath('save')
      const classDir = path.join(dir, SAMPLE)
      mkdirSync(classDir, { recursive: true })
      const file = path.join(classDir, download.suggestedFilename())
      await download.saveAs(file)
      expect(readFileSync(file, 'utf8')).toBe('// @bean: sampleService\n[3, 4]')

      const r = await stack.runCli(['--format', 'json', 'invoke', dir])
      expect(r.code).toBe(0)
      const out = JSON.parse(r.stdout)
      expect(out).toMatchObject({ total: 1, ok: 1, ng: 0 })
      expect(out.results[0].response.value).toBe(7)
    })

    test('画面: まとめて保存した ZIP を展開し、CLI で登録し直すと元の一覧に戻る', async ({ page }) => {
      const samples = path.join(root, 'demo', 'stub-samples')
      expect((await stack.runCli(['stub', 'put', samples])).code).toBe(0)
      await stack.putStub(SAMPLE, INT_STUB, '// 日本語\r\n9999\r\n')
      mkdirSync(test.info().outputPath('named', SAMPLE), { recursive: true })
      writeFileSync(test.info().outputPath('named', SAMPLE, 'toBeStubbed1(Integer,Integer)@注文 1.js'), 'proceed()')
      expect((await stack.runCli(['stub', 'put', test.info().outputPath('named')])).code).toBe(0)
      const stubsOf = async () =>
        (JSON.parse((await stack.runCli(['stub', 'list', '--format', 'json'])).stdout).stubs as {
          className: string
          method: string
          name?: string
          script: string
        }[]).map(({ className, method, name, script }) => ({ className, method, name, script }))
      const before = await stubsOf()
      expect(before).toHaveLength(4)
      expect(before.map((s) => s.name)).toContain('注文 1')

      await page.goto(stack.consoleUrl)
      const list = page.getByRole('region', { name: 'スタブ一覧' })
      await expect(list.getByRole('listitem')).toHaveCount(4)
      const [download] = await Promise.all([
        page.waitForEvent('download'),
        list.getByRole('button', { name: 'まとめて保存' }).click(),
      ])
      expect(download.suggestedFilename()).toMatch(/^sidedoor-stubs-\d{8}-\d{6}\.zip$/)
      const dir = test.info().outputPath('archive')
      mkdirSync(dir, { recursive: true })
      const zip = path.join(dir, download.suggestedFilename())
      await download.saveAs(zip)
      const expanded = path.join(dir, 'expanded')
      mkdirSync(expanded, { recursive: true })
      execFileSync(jarCommand(), ['xf', zip], { cwd: expanded })

      await list.getByRole('button', { name: '全解除' }).click()
      await page.getByRole('button', { name: 'すべて解除する' }).click()
      await expect(list.getByText('登録済みのスタブはありません。')).toBeVisible()
      expect(await stubsOf()).toHaveLength(0)

      expect((await stack.runCli(['stub', 'put', expanded])).code).toBe(0)
      expect(await stubsOf()).toEqual(before)
      expect(await stubbed1()).toBe('9999')
      await page.getByRole('button', { name: '再読込み' }).click()
      await expect(list.getByRole('listitem')).toHaveCount(4)
    })

    test('画面: スタブのスクリプトを保存できる', async ({ page }) => {
      await page.goto(stack.consoleUrl)
      await selectTarget(page, SAMPLE, INT_STUB)
      await page.getByRole('tab', { name: 'スタブ' }).click()
      await setScript(page, '戻り値のスクリプト', '9999')
      const [download] = await Promise.all([
        page.waitForEvent('download'),
        page.getByRole('tabpanel', { name: 'スタブ' }).getByRole('button', { name: '保存' }).click(),
      ])
      expect(download.suggestedFilename()).toBe('toBeStubbed1(Integer,Integer).js')
      mkdirSync(test.info().outputPath('save2'), { recursive: true })
      const file = test.info().outputPath('save2', 'x.js')
      await download.saveAs(file)
      expect(readFileSync(file, 'utf8')).toBe('9999')
    })
  })
}
