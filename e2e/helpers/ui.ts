import type { Page } from '@playwright/test'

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
