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

import { useCallback, useEffect, useRef, useState } from 'react'
import * as api from './api'
import { EMPTY_DOC, replaced, typed } from './components/Editor'
import type { ResultState } from './components/ResultView'
import { addHistory, clearHistory, HISTORY_KEY, loadHistory, markFailure } from './history'
import type { HistoryEntry } from './history'
import { reveal } from './reveal'
import { useLatest } from './useLatest'
import type { TargetState } from './useTarget'

/** 「呼出し」のタブの状態と操作。引数のスクリプト、結果、履歴を持つ。active は、このタブが選ばれているか。 */
export function useInvocation(target: TargetState, active: boolean) {
  const { committed, method, beanName, ready } = target
  const [doc, setDoc] = useState(EMPTY_DOC)
  // 入力直後(再描画の前)にキー操作が届いても最新の内容を使えるよう、同期的に更新する参照も持つ。
  const text = useRef('')
  const type = (script: string) => { text.current = script; setDoc(typed(script)) }
  const replace = (script: string) => { text.current = script; setDoc(replaced(script)) }
  const [result, setResult] = useState<ResultState>({ kind: 'idle' })
  const [history, setHistory] = useState<HistoryEntry[]>(loadHistory)
  const request = useLatest()

  // 別のタブでの履歴の変更を取り込む。
  useEffect(() => {
    const onStorage = (e: StorageEvent) => {
      if (e.key === HISTORY_KEY || e.key === null) setHistory(loadHistory())
    }
    window.addEventListener('storage', onStorage)
    return () => window.removeEventListener('storage', onStorage)
  }, [])

  const run = useCallback(async () => {
    if (!ready || request.running) return
    setResult({ kind: 'running' })
    const script = text.current
    const entry: HistoryEntry = { className: committed, method, beanName, script, at: Date.now() }
    setHistory((h) => addHistory(h, entry))
    const body = { className: committed, method, beanName: beanName || undefined, script: script.trim() ? script : undefined }
    const r = await request.run((signal) => api.invoke(body, signal))
    if (!r) return
    if (r.ok) {
      setResult({ kind: 'done', response: r.data })
      if (r.data.outcome === 'THREW') setHistory((h) => markFailure(h, entry, 'THREW'))
    } else {
      setResult({ kind: 'failed', failure: r.failure })
      setHistory((h) => markFailure(h, entry, 'ERROR'))
    }
  }, [ready, committed, method, beanName, request])

  const resultEl = useRef<HTMLDivElement>(null)
  // 結果が出たら、見える位置へ寄せる。結果が替わったときだけ動く。待つ間に別のタブへ移っていたら動かさない。
  useEffect(() => {
    if (active && (result.kind === 'done' || result.kind === 'failed')) reveal(resultEl.current)
  }, [result])

  /** 履歴から、対象とスクリプトを戻す。 */
  const select = (h: HistoryEntry) => {
    target.applyTarget({ className: h.className, method: h.method, beanName: h.beanName })
    replace(h.script)
  }

  return {
    doc,
    /** いまの引数のスクリプト。 */
    script: () => text.current,
    type,
    run,
    running: result.kind === 'running',
    result,
    resultEl,
    history,
    select,
    clearHistory: () => setHistory(clearHistory()),
  }
}

export type InvocationState = ReturnType<typeof useInvocation>
