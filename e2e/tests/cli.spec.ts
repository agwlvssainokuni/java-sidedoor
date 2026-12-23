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

import { cpSync, mkdirSync, writeFileSync } from 'node:fs'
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

    test('存在しない DIR は 2', async () => {
      const r = await stack.runCli(['invoke', path.join(tmpdir(), 'sidedoor-e2e-no-such-dir')])
      expect(r.code).toBe(2)
      expect(r.stderr).not.toBe('')
    })
  })
}
