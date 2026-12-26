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

import { expect, type Page } from '@playwright/test'

export const SAMPLE = 'cherry.sidedoor.demo.SampleService'

/** クラスを入力して確定し、メソッドを(正規の表記で)選ぶ。 */
export async function selectTarget(page: Page, className: string, method: string) {
  const input = page.getByLabel('クラス')
  await input.fill(className)
  await input.press('Enter')
  const select = page.getByLabel('メソッド')
  await select.locator(`option[value="${method}"]`).waitFor({ state: 'attached' })
  await select.selectOption(method)
}

/** エディタ(CodeMirror)に内容を入れる。 */
export async function setScript(page: Page, label: string, text: string) {
  const ed = page.getByRole('textbox', { name: label })
  await ed.click()
  await page.keyboard.press('ControlOrMeta+a')
  await page.keyboard.press('Delete')
  await page.keyboard.insertText(text)
}

/** 「スタブ」のタブの「登録」を押して、登録できたことを待つ。 */
export async function register(page: Page) {
  const panel = page.getByRole('tabpanel', { name: 'スタブ' })
  await panel.getByRole('button', { name: '登録', exact: true }).click()
  await expect(panel.getByText('登録しました。')).toBeVisible()
}

/** セキュリティヘッダ(docs/architecture.md §5.1)。 */
export function securityHeaders(res: Response) {
  return {
    'x-frame-options': res.headers.get('x-frame-options'),
    'x-content-type-options': res.headers.get('x-content-type-options'),
    'referrer-policy': res.headers.get('referrer-policy'),
    csp: res.headers.get('content-security-policy') ? 'present' : null,
  }
}

export const EXPECTED_SECURITY_HEADERS = {
  'x-frame-options': 'DENY',
  'x-content-type-options': 'nosniff',
  'referrer-policy': 'no-referrer',
  csp: 'present',
}
