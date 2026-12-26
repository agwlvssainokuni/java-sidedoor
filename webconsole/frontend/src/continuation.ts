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

import { javascriptLanguage } from '@codemirror/lang-javascript'

/** 前の行の続きとして読まれる行。行番号は1から。 */
export interface Continuation {
  /** 続きとして読まれる行。 */
  line: number
  /** その前の文が終わっている行。 */
  previous: number
  /** 続きと読まれるもとになった、行の先頭の文字。 */
  opener: string
}

/** 続きになりうる節点と、それを持つ親。呼出しの引数、添字、テンプレートリテラル。 */
const PARENTS: Record<string, RegExp> = {
  ArgList: /^(Call|New)Expression$/,
  '[': /^MemberExpression$/,
  TemplateString: /^TaggedTemplateExpression$/,
}

/**
 * 直前にあれば続きにならないもの。解析器は続きとみなすが、実際の JavaScript では、本体が { } のアロー関数と、x++ の後には
 * 呼出しや添字を書けないので、別の文になる。?. は、わざと続けている。
 */
const SEPARATES = /^(ArrowFunction|PostfixExpression|\?\.)$/

/**
 * 行の先頭が ( [ ` なのに、前の文に ; がないので、前の行の続きとして読まれる行を探す。
 *
 * 構文としては正しいので登録や実行はでき、「stock is not defined」のような、原因の分かりにくい誤りになる。
 */
export function findContinuations(script: string): Continuation[] {
  const lineAt = (pos: number) => script.slice(0, pos).split('\n').length
  const found: Continuation[] = []
  javascriptLanguage.parser.parse(script).iterate({
    enter: ({ node }) => {
      if (!node.parent || !PARENTS[node.name]?.test(node.parent.name)) return
      let before = node.prevSibling
      while (before && /Comment$/.test(before.name)) before = before.prevSibling
      if (!before || SEPARATES.test(before.name)) return
      const lineStart = script.lastIndexOf('\n', node.from - 1) + 1
      if (before.to > lineStart || script.slice(lineStart, node.from).trim() !== '') return
      found.push({ line: lineAt(node.from), previous: lineAt(before.to), opener: script[node.from]! })
    },
  })
  return found.sort((a, b) => a.line - b.line)
}
