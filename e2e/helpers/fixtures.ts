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
