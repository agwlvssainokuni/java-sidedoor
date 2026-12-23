import type { BeanInfo } from './types'

// 内部実装の Bean が候補を埋めないよう、フレームワークのものは後ろに回す。
const FRAMEWORK_PREFIXES = [
  'org.springframework.',
  'org.apache.',
  'org.hibernate.',
  'org.thymeleaf.',
  'jakarta.',
  'javax.',
  'java.',
  'jdk.',
  'com.sun.',
  'com.zaxxer.',
  'com.fasterxml.',
  'tools.jackson.',
  'io.micrometer.',
  'ch.qos.',
]

export function isFrameworkClass(className: string): boolean {
  return FRAMEWORK_PREFIXES.some((p) => className.startsWith(p))
}

/** datalist 用。重複を除き、アプリのクラス、フレームワークのクラスの順に並べる。 */
export function classCandidates(beans: BeanInfo[]): BeanInfo[] {
  const seen = new Set<string>()
  const unique = beans.filter((b) => {
    if (seen.has(b.className)) return false
    seen.add(b.className)
    return true
  })
  const app = unique.filter((b) => !isFrameworkClass(b.className))
  const fw = unique.filter((b) => isFrameworkClass(b.className))
  return [...app, ...fw]
}

/** 完全修飾名の型を単純名にした表記。methods の候補が手元にないときの代用。 */
export function toShortMethod(method: string): string {
  return method.replace(/[\w$.]+/g, (t) => t.slice(Math.max(t.lastIndexOf('.'), t.lastIndexOf('$')) + 1))
}

export function simpleClassName(className: string): string {
  return className.slice(className.lastIndexOf('.') + 1)
}
