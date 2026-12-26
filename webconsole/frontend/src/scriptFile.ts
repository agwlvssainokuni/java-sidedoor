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

import { withStubName } from './targets'

// cli の ScriptFile と同じ判定。名前が空白だけの指定は、指定とみなさない。
const BEAN_COMMENT = /^\/\/\s*@bean:(.*)$/

/** 先頭から続くコメント行と空行の中に @bean 指定があるか(docs/architecture.md §3.6)。 */
export function hasBeanComment(script: string): boolean {
  for (const line of script.split(/\r?\n/)) {
    const t = line.trim()
    if (t === '') continue
    if (!t.startsWith('//')) return false
    const m = BEAN_COMMENT.exec(t)
    if (m && m[1]!.trim() !== '') return true
  }
  return false
}

/** 保存する内容。Bean を選んでいて、まだ指定がなければ先頭に付ける。 */
export function buildScriptFile(script: string, beanName: string): string {
  if (!beanName || hasBeanComment(script)) return script
  return `// @bean: ${beanName}\n${script}`
}

/** 名前のあるスタブは `<メソッド>@<名前>.js`。 */
export function scriptFileName(shortMethod: string, name = ''): string {
  return `${withStubName(shortMethod, name)}.js`
}

export function downloadText(fileName: string, text: string) {
  downloadBlob(fileName, new Blob([text], { type: 'text/javascript;charset=utf-8' }))
}

export function downloadBlob(fileName: string, blob: Blob) {
  const url = URL.createObjectURL(blob)
  const a = document.createElement('a')
  a.href = url
  a.download = fileName
  document.body.appendChild(a)
  a.click()
  a.remove()
  setTimeout(() => URL.revokeObjectURL(url), 1000)
}

/** まとめて保存する ZIP の名前。ブラウザの現地時刻を使う。 */
export function stubArchiveFileName(now: Date): string {
  const p = (n: number) => String(n).padStart(2, '0')
  const date = `${now.getFullYear()}${p(now.getMonth() + 1)}${p(now.getDate())}`
  const time = `${p(now.getHours())}${p(now.getMinutes())}${p(now.getSeconds())}`
  return `sidedoor-stubs-${date}-${time}.zip`
}
