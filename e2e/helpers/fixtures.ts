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

import { expect, test as base } from '@playwright/test'

/**
 * page に、コンソールエラー・ページ例外・CSP 違反の監視を付ける。
 * テストの終了時に1件でもあれば失敗させる。意図した 4xx/5xx の読込みエラー(Failed to load resource)は除く。
 */
export const test = base.extend<{ allowedErrors: RegExp[] }>({
  allowedErrors: [[], { option: true }],
  page: async ({ page, allowedErrors }, use) => {
    const problems: string[] = []
    await page.addInitScript(() => {
      document.addEventListener('securitypolicyviolation', (e) => {
        console.error(`CSP違反: ${e.violatedDirective} ${e.blockedURI}`)
      })
    })
    page.on('console', (m) => {
      if (m.type() !== 'error') return
      const t = m.text()
      if (/Failed to load resource/.test(t)) return
      if (allowedErrors.some((re) => re.test(t))) return
      problems.push(`console: ${t}`)
    })
    page.on('pageerror', (e) => problems.push(`pageerror: ${e.message}`))
    await use(page)
    expect(problems, 'コンソールエラー・CSP 違反がないこと').toEqual([])
  },
})

export { expect }
