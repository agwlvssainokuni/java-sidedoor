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
import type { OpMessage } from './components/OpStatus'
import { isUnsupported } from './recording'
import type { Comparison, Failure, RecordDetail, RecordScript, RecordSummary } from './types'

export type RecordingStatus =
  | { kind: 'idle' } // 記録のタブをまだ開いていない
  | { kind: 'loading' }
  | { kind: 'ready'; enabled: boolean }
  | { kind: 'unsupported' }
  | { kind: 'failed'; failure: Failure }

export type ComparisonState =
  | { kind: 'idle' }
  | { kind: 'running' }
  | { kind: 'done'; comparison: Comparison }
  | { kind: 'failed'; failure: Failure }

export type DetailState =
  | { kind: 'idle' }
  | { kind: 'loading'; id: number }
  | { kind: 'done'; detail: RecordDetail }
  | { kind: 'failed'; id: number; failure: Failure }

/** 記録からのスクリプト作成。key は、押したボタンを区別する(進行と失敗をその近くに示すため)。 */
export type ScriptState =
  | { kind: 'idle' }
  | { kind: 'loading'; key: string }
  | { kind: 'failed'; key: string; failure: Failure }

const NO_MSG: OpMessage = { kind: 'none' }

/**
 * 呼出しの記録の状態と操作。記録のタブを初めて開いたときから API を呼ぶ。
 * 要求は種類ごとに1つだけ生かし、古い要求の応答は中断して捨てる。
 */
export function useRecording(active: boolean) {
  const [status, setStatus] = useState<RecordingStatus>({ kind: 'idle' })
  const [records, setRecords] = useState<RecordSummary[] | null>(null)
  const [listFailure, setListFailure] = useState<Failure | null>(null)
  const [msg, setMsg] = useState<OpMessage>(NO_MSG)
  const [busy, setBusy] = useState(false)
  const [baseId, setBaseId] = useState<number | null>(null)
  const [targetId, setTargetId] = useState<number | null>(null)
  const [comparison, setComparison] = useState<ComparisonState>({ kind: 'idle' })
  const [detail, setDetail] = useState<DetailState>({ kind: 'idle' })
  const [script, setScript] = useState<ScriptState>({ kind: 'idle' })

  const started = useRef(false)
  const busyRef = useRef(false)
  const statusCtl = useRef<AbortController | null>(null)
  const listCtl = useRef<AbortController | null>(null)
  const compareCtl = useRef<AbortController | null>(null)
  const detailCtl = useRef<AbortController | null>(null)
  const scriptCtl = useRef<AbortController | null>(null)

  /** 待っているスクリプトの作成と、前の失敗の表示を捨てる。key は位置なので、中身が替わると別のボタンを指してしまう。 */
  const resetScript = useCallback(() => {
    scriptCtl.current?.abort()
    scriptCtl.current = null
    setScript({ kind: 'idle' })
  }, [])

  const reloadList = useCallback(async () => {
    listCtl.current?.abort()
    const c = new AbortController()
    listCtl.current = c
    const r = await api.fetchRecords(c.signal)
    if (c.signal.aborted) return
    if (r.ok) {
      setRecords(r.data)
      setListFailure(null)
      // 一覧から消えた記録は、選択に残さない。
      const ids = new Set(r.data.map((x) => x.id))
      setBaseId((id) => (id !== null && ids.has(id) ? id : null))
      setTargetId((id) => (id !== null && ids.has(id) ? id : null))
    } else if (r.failure.type !== 'aborted') {
      setListFailure(r.failure)
    }
  }, [])

  const loadStatus = useCallback(async () => {
    statusCtl.current?.abort()
    const c = new AbortController()
    statusCtl.current = c
    setStatus({ kind: 'loading' })
    const r = await api.fetchRecording(c.signal)
    if (c.signal.aborted) return
    if (r.ok) setStatus({ kind: 'ready', enabled: r.data.enabled })
    else if (isUnsupported(r.failure)) setStatus({ kind: 'unsupported' })
    else if (r.failure.type !== 'aborted') setStatus({ kind: 'failed', failure: r.failure })
  }, [])

  // 初めて開いたときだけ読み込む。開発時の二重実行でも、後始末のあとにもう一度読み込む。
  useEffect(() => {
    if (active && !started.current) {
      started.current = true
      void loadStatus()
      void reloadList()
    }
  }, [active, loadStatus, reloadList])

  // 別のタブへ移ったら、待っているスクリプトの作成は捨てる。
  useEffect(() => {
    if (!active) resetScript()
  }, [active, resetScript])

  useEffect(
    () => () => {
      scriptCtl.current?.abort()
      started.current = false
      statusCtl.current?.abort()
      listCtl.current?.abort()
      compareCtl.current?.abort()
      detailCtl.current?.abort()
    },
    [],
  )

  /** 状態の取得が失敗したときの取り直し。 */
  const retry = useCallback(() => {
    void loadStatus()
    void reloadList()
  }, [loadStatus, reloadList])

  // 変更の操作は同時に1つだけ。
  async function exclusive(text: string, op: () => Promise<void>) {
    if (busyRef.current) return
    busyRef.current = true
    setBusy(true)
    setMsg({ kind: 'busy', text })
    try {
      await op()
    } finally {
      busyRef.current = false
      setBusy(false)
    }
  }

  const setEnabled = (enabled: boolean) =>
    exclusive(enabled ? '記録を始めています…' : '記録を止めています…', async () => {
      statusCtl.current?.abort() // 取得中の古い状態で、操作の結果を上書きしない
      const r = await api.putRecording(enabled)
      if (r.ok) {
        setStatus({ kind: 'ready', enabled: r.data.enabled })
        setMsg(NO_MSG)
        if (!enabled) void reloadList()
      } else {
        setMsg({ kind: 'failed', failure: r.failure })
      }
    })

  const clearAll = () =>
    exclusive('記録を消去しています…', async () => {
      const r = await api.deleteRecords()
      if (r.ok) {
        listCtl.current?.abort()
        compareCtl.current?.abort()
        detailCtl.current?.abort()
        resetScript()
        setRecords([])
        setListFailure(null)
        setBaseId(null)
        setTargetId(null)
        setComparison({ kind: 'idle' })
        setDetail({ kind: 'idle' })
        setMsg({ kind: 'ok', text: `${r.data.removed} 件の記録を消去しました。` })
      } else {
        setMsg({ kind: 'failed', failure: r.failure })
        void reloadList()
      }
    })

  // 選択が変わったら、比較中の要求は捨てる(終わった結果は、どの2件のものか示して残す)。
  const dropRunningComparison = () => {
    compareCtl.current?.abort()
    setComparison((s) => (s.kind === 'running' ? { kind: 'idle' } : s))
  }
  const selectBase = (id: number) => {
    dropRunningComparison()
    setBaseId(id)
  }
  const selectTarget = (id: number) => {
    dropRunningComparison()
    setTargetId(id)
  }

  const canCompare = baseId !== null && targetId !== null && baseId !== targetId

  const compare = async () => {
    if (!canCompare || comparison.kind === 'running') return
    compareCtl.current?.abort()
    resetScript()
    const c = new AbortController()
    compareCtl.current = c
    setComparison({ kind: 'running' })
    const r = await api.fetchComparison(baseId, targetId, c.signal)
    if (c.signal.aborted) return
    if (r.ok) setComparison({ kind: 'done', comparison: r.data })
    else if (r.failure.type === 'aborted') setComparison({ kind: 'idle' })
    else setComparison({ kind: 'failed', failure: r.failure })
  }

  /** 内容を開く。開いている記録をもう一度選べば閉じる。 */
  const toggleDetail = async (id: number) => {
    detailCtl.current?.abort()
    resetScript()
    if (detail.kind !== 'idle' && openId(detail) === id) {
      setDetail({ kind: 'idle' })
      return
    }
    const c = new AbortController()
    detailCtl.current = c
    setDetail({ kind: 'loading', id })
    const r = await api.fetchRecord(id, c.signal)
    if (c.signal.aborted) return
    if (r.ok) setDetail({ kind: 'done', detail: r.data })
    else if (r.failure.type === 'aborted') setDetail({ kind: 'idle' })
    else setDetail({ kind: 'failed', id, failure: r.failure })
  }

  /** 記録した呼出しと同じ結果になるスクリプトを作る。成功したら onDone に渡す。同時には1つだけ。 */
  const makeScript = async (key: string, id: number, call: number, onDone: (s: RecordScript) => void) => {
    if (scriptCtl.current) return
    const c = new AbortController()
    scriptCtl.current = c
    setScript({ kind: 'loading', key })
    const r = await api.fetchRecordScript(id, call, c.signal)
    if (c.signal.aborted) return
    scriptCtl.current = null
    if (r.ok) {
      setScript({ kind: 'idle' })
      onDone(r.data)
    } else if (r.failure.type === 'aborted') setScript({ kind: 'idle' })
    else setScript({ kind: 'failed', key, failure: r.failure })
  }

  return {
    status,
    records,
    listFailure,
    msg,
    busy,
    baseId,
    targetId,
    canCompare,
    comparison,
    detail,
    script,
    makeScript,
    retry,
    reloadList: () => {
      setMsg(NO_MSG)
      return reloadList()
    },
    setEnabled,
    clearAll,
    selectBase,
    selectTarget,
    compare,
    toggleDetail,
  }
}

export const openId = (d: DetailState): number | null =>
  d.kind === 'loading' || d.kind === 'failed' ? d.id : d.kind === 'done' ? d.detail.id : null
