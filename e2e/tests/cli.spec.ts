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

import { cpSync, mkdirSync, rmSync, writeFileSync } from 'node:fs'
import { tmpdir } from 'node:os'
import path from 'node:path'
import { expect, test } from '@playwright/test'
import { root, startStack, type Stack } from '../helpers/stack'
import { SAMPLE } from '../helpers/ui'

const STUBBED1_URL = '/api/sample/stubbed1/int?p1=1030&p2=204'
const INT_FILE = 'toBeStubbed1(Integer,Integer).js'
const samples = (...p: string[]) => path.join(root, 'demo', ...p)

/** 一時ディレクトリに「クラス名/ファイル」の形でスクリプトを作る。 */
function scriptDir(files: Record<string, string>) {
  const dir = test.info().outputPath('scripts')
  for (const [rel, body] of Object.entries(files)) {
    mkdirSync(path.dirname(path.join(dir, rel)), { recursive: true })
    writeFileSync(path.join(dir, rel), body)
  }
  return dir
}

for (const keyed of [false, true]) {
  test.describe(`CLI(共有キー${keyed ? 'あり' : 'なし'})`, () => {
    let stack: Stack

    test.beforeAll(async () => {
      const key = keyed ? 'shared-secret' : undefined
      stack = await startStack({ demoKey: key, cliKey: key, console: false })
    })
    test.afterAll(async () => {
      await stack?.stop()
    })
    test.beforeEach(async () => {
      await stack.clearStubs()
    })

    const stubbed1 = async () => (await stack.demoFetch(STUBBED1_URL)).text()

    test('invoke demo/invoke-samples が成功する', async () => {
      const r = await stack.runCli(['invoke', samples('invoke-samples')])
      expect(r.stdout).toMatch(/total=\d+ ok=\d+ ng=0/)
      expect(r.code).toBe(0)
    })

    test('stub put → show → remove が反映される', async () => {
      const dir = scriptDir({})
      mkdirSync(path.join(dir, SAMPLE), { recursive: true })
      cpSync(samples('stub-samples', SAMPLE, INT_FILE), path.join(dir, SAMPLE, INT_FILE))

      expect(await stubbed1()).toBe('1234')
      const put = await stack.runCli(['stub', 'put', dir])
      expect(put.code).toBe(0)
      expect(await stubbed1()).toBe('9999')
      const show = await stack.runCli(['stub', 'show', dir])
      expect(show.code).toBe(0)
      expect(show.stdout).toContain('9999')
      const remove = await stack.runCli(['stub', 'remove', dir])
      expect(remove.code).toBe(0)
      expect(await stubbed1()).toBe('1234')
    })

    test('アスペクトの範囲の外のメソッドの stub put は、成功し、効かない見込みの理由を出す', async () => {
      const put = await stack.runCli(['stub', 'put', scriptDir({
        'cherry.sidedoor.demo.shop.web.StockController/find(String).js': 'null',
        [`${SAMPLE}/${INT_FILE}`]: '9999',
      })])
      expect(put.code).toBe(0)
      expect(put.stdout.match(/ineffective: .*/g)).toEqual([expect.stringContaining('アスペクトの範囲に入っていません')])
    })

    test('名前を付けた複数のスタブが、名前の順に proceed() でつながる', async () => {
      const dir = scriptDir({
        [`${SAMPLE}/toBeStubbed1(Integer,Integer).js`]: 'proceed() + 1',
        [`${SAMPLE}/toBeStubbed1(Integer,Integer)@b.js`]: 'arg0 === 1030 ? proceed() * 10 : proceed()',
        [`${SAMPLE}/toBeStubbed1(Integer,Integer)@a-ほかの引数.js`]: 'arg0 === 1 ? 0 : proceed()',
      })
      const cli = async (...args: string[]) => {
        const r = await stack.runCli(args)
        expect(r.code, r.stdout + r.stderr).toBe(0)
        return r.stdout
      }
      await cli('stub', 'put', dir)
      expect(await stubbed1()).toBe('12350')
      const names = async () => (JSON.parse(await cli('stub', 'list', '--format', 'json')).stubs as { name?: string }[]).map((x) => x.name)
      expect(await names()).toEqual(['a-ほかの引数', 'b', undefined])

      // 1つだけ外す。
      rmSync(path.join(dir, SAMPLE, 'toBeStubbed1(Integer,Integer)@a-ほかの引数.js'))
      rmSync(path.join(dir, SAMPLE, 'toBeStubbed1(Integer,Integer).js'))
      await cli('stub', 'remove', dir)
      expect(await names()).toEqual(['a-ほかの引数', undefined])
      expect(await stubbed1()).toBe('1235')
    })

    test('stub put --replace は、ファイルの中身と同じにし、失敗があれば外さない', async () => {
      const file = (name: string) => `${SAMPLE}/toBeStubbed1(Integer,Integer)${name}.js`
      const dir = scriptDir({ [file('@a')]: 'proceed() + 1', [file('')]: '5' })
      expect((await stack.runCli(['stub', 'put', dir])).code).toBe(0)
      expect(await stubbed1()).toBe('6')

      // 名前を替え、1つ消す。
      rmSync(path.join(dir, file('@a')))
      rmSync(path.join(dir, file('')))
      scriptDir({ [file('@b')]: 'proceed() + 2' })
      expect((await stack.runCli(['stub', 'put', dir])).stdout).toContain('total=1 ok=1 ng=0\n')
      expect(await stubbed1(), '--replace がなければ、前のものが残る').toBe('8')
      scriptDir({ [file('@誤り')]: '1 +' })
      const failed = await stack.runCli(['stub', 'put', dir, '--replace'])
      expect(failed.code).toBe(1)
      expect(failed.stderr).toContain('失敗したファイルがあるので、ほかのスタブを外しませんでした')
      expect(await stubbed1()).toBe('8')

      rmSync(path.join(dir, file('@誤り')))
      const replaced = await stack.runCli(['stub', 'put', dir, '--replace'])
      expect(replaced.code, replaced.stderr).toBe(0)
      expect(replaced.stdout).toMatch(/REMOVED .*#toBeStubbed1\(.*\)@a\n/)
      expect(replaced.stdout).toContain('total=1 ok=1 ng=0 removed=2\n')
      expect(await stubbed1()).toBe('1236')
    })

    test('stub list と clear', async () => {
      expect((await stack.runCli(['stub', 'put', samples('stub-samples')])).code).toBe(0)

      const list = await stack.runCli(['stub', 'list', '--format', 'json'])
      expect(list.code).toBe(0)
      expect(JSON.parse(list.stdout).stubs).toHaveLength(3)
      const other = await stack.runCli(['stub', 'list', '--class', 'no.such.Clazz', '--format', 'json'])
      expect(JSON.parse(other.stdout).stubs).toHaveLength(0)

      const clear = await stack.runCli(['stub', 'clear', '--format', 'json'])
      expect(clear.code).toBe(0)
      expect(JSON.parse(clear.stdout)).toEqual({ removed: 3 })
      expect(await stubbed1()).toBe('1234')
      expect(JSON.parse((await stack.runCli(['stub', 'list', '--format', 'json'])).stdout).stubs).toHaveLength(0)
    })

    test('--format json は1つの JSON 文書だけを出す', async () => {
      const r = await stack.runCli(['invoke', samples('invoke-samples'), '--format', 'json'])
      expect(r.code).toBe(0)
      const doc = JSON.parse(r.stdout)
      expect(doc.ng).toBe(0)
      expect(doc.ok).toBe(doc.total)
      expect(doc.results).toHaveLength(doc.total)
    })

    test('存在しないクラスのファイルがあると 1 になり、残りも処理される', async () => {
      const dir = scriptDir({
        [`${SAMPLE}/toBeInvoked1.js`]: '[1, 2]',
        'no.such.Clazz/foo.js': '[1]',
      })
      const r = await stack.runCli(['invoke', dir, '--format', 'json'])
      expect(r.code).toBe(1)
      const doc = JSON.parse(r.stdout)
      expect(doc).toMatchObject({ total: 2, ok: 1, ng: 1 })
      const ok = doc.results.find((x: { ok: boolean }) => x.ok)
      expect(ok.response.value).toBe(3)
    })

    test('record で記録を始めて比べ、失敗の原因の候補を示す', async () => {
      const order = async () =>
        (await stack.demoFetch('/api/orders', {
          method: 'POST',
          headers: { 'Content-Type': 'application/json' },
          body: JSON.stringify({ orderNo: 'CLI-1', customerId: 'C001', productCode: 'P002', quantity: 1 }),
        })).status
      const none = await stack.runCli(['record', 'compare'])
      expect(none.code).toBe(1)
      expect(none.stderr).toContain('比べる相手の記録がありません')

      expect((await stack.runCli(['record', 'start'])).stdout).toContain('recording=true')
      expect(await order()).toBe(201)
      expect(await order()).toBe(409)
      const list = await stack.runCli(['record', 'list'])
      expect(list.code).toBe(0)
      expect(list.stdout).toContain('#2 409 POST /api/orders')
      expect(list.stdout).toContain('OrderService#place("CLI-1", "C001", "P002", 1)')
      expect(list.stdout).toContain('suggested: base=#1 target=#2')

      // 記録を省いても、番号で指定しても、同じ組を比べる。
      const compared = await stack.runCli(['record', 'compare'])
      expect(compared.code).toBe(0)
      expect(compared.stdout.trimEnd().split(/\r?\n/).at(-1)).toMatch(/^candidate: \[\d+\] EXCEPTION .*\.PaymentGateway#charge\(java\.lang\.String,java\.math\.BigDecimal\)$/)
      expect((await stack.runCli(['record', 'compare', '--base', '1', '--target', '#2'])).stdout).toBe(compared.stdout)

      const show = await stack.runCli(['record', 'show', '2'])
      expect(show.code).toBe(0)
      expect(show.stdout).toMatch(/threw: .*DuplicatePaymentException/)
      expect((await stack.runCli(['record', 'show', '99'])).stderr).toContain('記録 99 がありません')

      expect((await stack.runCli(['record', 'stop'])).stdout).toContain('recording=false')
      expect((await stack.runCli(['record', 'clear'])).stdout).toContain('removed=2')
    })

    test('record stub と stub put を1回ずつ行えば、2回目に失敗する注文が、何度でも成功する', async () => {
      const order = async (orderNo: string) =>
        (await stack.demoFetch('/api/orders', {
          method: 'POST',
          headers: { 'Content-Type': 'application/json' },
          body: JSON.stringify({ orderNo, customerId: 'C001', productCode: 'P002', quantity: 1 }),
        })).status
      const dir = scriptDir({})
      const cli = async (...args: string[]) => {
        const r = await stack.runCli(args)
        expect(r.code, r.stderr).toBe(0)
        return r.stdout
      }
      await cli('record', 'start')
      // 原因は2つ(決済の二重受付、注文番号の重複)あるが、まとめて直る。
      for (const orderNo of ['CLI-2', 'CLI-3']) {
        expect(await order(orderNo)).toBe(201)
        expect(await order(orderNo)).toBe(409)
        const made = await cli('record', 'stub', dir)
        expect([...made.matchAll(/target: .*\.(\w+#\w+)\(/g)].map((m) => m[1])).toEqual(
          ['PaymentGateway#charge', 'OrderRepository#insert', 'MailClient#send'])
        await cli('stub', 'put', dir)
        expect(await order(orderNo)).toBe(201)
      }
      // 別の注文の分は、名前の違う別のファイルになるので、先の分も効いたまま。
      expect(await order('CLI-2')).toBe(201)
      const list = await cli('stub', 'list')
      expect(list).toMatch(/PaymentGateway#charge\(.*\)@CLI-2,800\.00\n/)
      expect(list).toMatch(/PaymentGateway#charge\(.*\)@CLI-3,800\.00\n/)
      expect(list).toContain('total=6')

      // 更新だけを取り消すスタブ。
      await cli('stub', 'clear')
      expect(await cli('record', 'stub', dir, '--rollback')).toMatch(/target: .*OrderService#place\(/)
      await cli('record', 'stop')
      await cli('record', 'clear')
    })

    test('存在しない DIR は 2', async () => {
      const r = await stack.runCli(['invoke', path.join(tmpdir(), 'sidedoor-e2e-no-such-dir')])
      expect(r.code).toBe(2)
      expect(r.stderr).not.toBe('')
    })
  })
}
