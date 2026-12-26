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

import { useEffect, useRef } from 'react'
import { defaultKeymap, history, historyKeymap, isolateHistory } from '@codemirror/commands'
import { javascript } from '@codemirror/lang-javascript'
import { bracketMatching, HighlightStyle, syntaxHighlighting } from '@codemirror/language'
import { Annotation, EditorState } from '@codemirror/state'
import { drawSelection, EditorView, keymap, lineNumbers, placeholder as placeholderExt } from '@codemirror/view'
import { tags as t } from '@lezer/highlight'

/** 親からの値の反映で起きた変更は、onChange に返さない。 */
const external = Annotation.define<boolean>()

// 色は CSS 変数で持ち、ライト・ダークを CSS 側で切り替える。
const highlight = HighlightStyle.define([
  { tag: [t.keyword, t.operatorKeyword, t.modifier], color: 'var(--syn-keyword)' },
  { tag: [t.string, t.regexp], color: 'var(--syn-string)' },
  { tag: [t.number, t.bool, t.null], color: 'var(--syn-number)' },
  { tag: [t.comment], color: 'var(--syn-comment)', fontStyle: 'italic' },
  { tag: [t.function(t.variableName), t.function(t.propertyName)], color: 'var(--syn-function)' },
  { tag: [t.propertyName, t.definition(t.variableName)], color: 'var(--syn-property)' },
  { tag: [t.className, t.typeName], color: 'var(--syn-function)' },
])

const theme = EditorView.theme({
  '&': { backgroundColor: 'var(--code-bg)', color: 'var(--fg)' },
  '.cm-content': { caretColor: 'var(--fg)', fontFamily: 'var(--mono)' },
  '.cm-gutters': {
    backgroundColor: 'var(--code-bg)',
    color: 'var(--fg-muted)',
    border: 'none',
    fontFamily: 'var(--mono)',
  },
  '.cm-cursor': { borderLeftColor: 'var(--fg)' },
  '&.cm-focused > .cm-scroller > .cm-selectionLayer .cm-selectionBackground, .cm-selectionBackground':
    { backgroundColor: 'var(--selection)' },
  '.cm-placeholder': { color: 'var(--fg-muted)' },
})

/**
 * エディタの内容。入力中の内容はエディタ自身が正とし、外から差し替えるときだけ rev を進める。
 * text の変化を書き戻すと、遅れて届いた古い値で入力中の文字が消えることがある。
 */
export interface ScriptDoc {
  text: string
  rev: number
}

export const EMPTY_DOC: ScriptDoc = { text: '', rev: 0 }
export const typed = (text: string) => (d: ScriptDoc): ScriptDoc => ({ ...d, text })
export const replaced = (text: string) => (d: ScriptDoc): ScriptDoc => ({ text, rev: d.rev + 1 })

interface Props {
  label: string
  doc: ScriptDoc
  onChange: (value: string) => void
  /** Ctrl/Cmd+Enter */
  onRun?: () => void
  placeholder?: string
}

/** CodeMirror の薄いラッパ。Tab キーはフォーカス移動に使うため、編集には割り当てない。 */
export function Editor({ label, doc, onChange, onRun, placeholder }: Props) {
  const host = useRef<HTMLDivElement>(null)
  const view = useRef<EditorView | null>(null)
  const onChangeRef = useRef(onChange)
  const onRunRef = useRef(onRun)
  onChangeRef.current = onChange
  onRunRef.current = onRun

  useEffect(() => {
    const v = new EditorView({
      parent: host.current!,
      state: EditorState.create({
        doc: doc.text,
        extensions: [
          keymap.of([
            {
              key: 'Mod-Enter',
              run: () => {
                onRunRef.current?.()
                return true
              },
            },
            ...defaultKeymap,
            ...historyKeymap,
          ]),
          lineNumbers(),
          history(),
          drawSelection(),
          bracketMatching(),
          javascript(),
          syntaxHighlighting(highlight),
          EditorView.lineWrapping,
          EditorView.contentAttributes.of({ 'aria-label': label, spellcheck: 'false' }),
          ...(placeholder ? [placeholderExt(placeholder)] : []),
          theme,
          EditorView.updateListener.of((u) => {
            if (u.docChanged && !u.transactions.some((tr) => tr.annotation(external))) {
              onChangeRef.current(u.state.doc.toString())
            }
          }),
        ],
      }),
    })
    view.current = v
    return () => v.destroy()
    // 初期化は一度だけ。差し替えは下の effect で反映する。
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [])

  useEffect(() => {
    const v = view.current
    if (v && v.state.doc.toString() !== doc.text) {
      v.dispatch({
        changes: { from: 0, to: v.state.doc.length, insert: doc.text },
        // 直前の入力とまとめて取り消されると、置き換える前の内容に戻れない。
        annotations: [external.of(true), isolateHistory.of('full')],
      })
    }
    // text には依存させない(ScriptDoc の説明を参照)。
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [doc.rev])

  return <div className="editor" ref={host} />
}
