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

import type { BeanInfo, MethodInfo } from './types'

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

/** メソッドの選択肢の文言。選択欄が狭くても読めるよう、実際の型は引数のすぐ後ろに置く。 */
export function methodLabel(m: MethodInfo): string {
  const types = m.actualMethod?.slice(m.actualMethod.indexOf('(') + 1, -1)
  return `${m.shortMethod}${types ? ` [実際の型: ${types}]` : ''} → ${m.actualReturnType ?? simpleClassName(m.returnType)}`
}

export function simpleClassName(className: string): string {
  return className.slice(className.lastIndexOf('.') + 1)
}

/** スタブの名前があれば、メソッドの表記に `@<名前>` を付ける。ファイル名も同じ形。 */
export function withStubName(method: string, name = ''): string {
  return name === '' ? method : `${method}@${name}`
}

/**
 * スタブを見分けるキー。
 * 入れ子のクラスは `a.B.C` と打っても受け付けられるが、サーバは `a.B$C` と返すので、同じとみなす。
 */
export function stubKey(className: string, method: string, name = ''): string {
  return withStubName(`${className.replaceAll('$', '.')}#${method}`, name)
}

/** 例: OrderService#place(String)。クラスは単純名、メソッドは引数の型の単純名。 */
export function shortName(className: string, method: string): string {
  return `${simpleClassName(className)}#${toShortMethod(method)}`
}
