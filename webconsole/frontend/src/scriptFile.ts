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

export function scriptFileName(shortMethod: string): string {
  return `${shortMethod}.js`
}

export function downloadText(fileName: string, text: string) {
  const url = URL.createObjectURL(new Blob([text], { type: 'text/javascript;charset=utf-8' }))
  const a = document.createElement('a')
  a.href = url
  a.download = fileName
  document.body.appendChild(a)
  a.click()
  a.remove()
  setTimeout(() => URL.revokeObjectURL(url), 1000)
}
