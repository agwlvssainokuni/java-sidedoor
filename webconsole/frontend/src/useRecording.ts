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
import { AUTO_REFRESH_MS, isUnsupported, suggestPair } from './recording'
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

/** 一覧の中身が前と同じか。同じなら state を更新せず、再描画を避ける。 */
const sameJson = (a: unknown, b: unknown) => a === b || JSON.stringify(a) === JSON.stringify(b)

/** 表示中の画面か。隠れている間は自動で取り直さない。 */
const isVisible = () => document.visibilityState === 'visible'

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
  // 手で選んだ組。null の間は、いまの一覧からの提案を使う。
  const [manual, setManual] = useState<{ baseId: number | null; targetId: number | null } | null>(null)
  const [comparison, setComparison] = useState<ComparisonState>({ kind: 'idle' })
  const [detail, setDetail] = useState<DetailState>({ kind: 'idle' })
  const [script, setScript] = useState<ScriptState>({ kind: 'idle' })
  const [auto, setAuto] = useState(true)
  const [visible, setVisible] = useState(isVisible)

  const started = useRef(false)
  const busyRef = useRef(false)
  const statusCtl = useRef<AbortController | null>(null)
  const listCtl = useRef<AbortController | null>(null)
  const compareCtl = useRef<AbortController | null>(null)
  const detailCtl = useRef<AbortController | null>(null)
  const scriptCtl = useRef<AbortController | null>(null)
  // 自動の取り直しの要求。手動の一覧の要求(listCtl)とは別に持ち、手動の要求を中断しない。
  const autoCtl = useRef<AbortController | null>(null)
  // 最初にタブを開いたときの読込みの直後は、すぐには取り直さない(二重に要求しないため)。
  const justLoaded = useRef(false)

  /** 待っているスクリプトの作成と、前の失敗の表示を捨てる。key は位置なので、中身が替わると別のボタンを指してしまう。 */
  const resetScript = useCallback(() => {
    scriptCtl.current?.abort()
    scriptCtl.current = null
    setScript({ kind: 'idle' })
  }, [])

  /** 一覧の取得結果を反映する。手動と自動の取得で共通。 */
  const reflectList = useCallback((data: RecordSummary[]) => {
    setRecords((p) => (p !== null && sameJson(p, data) ? p : data))
    setListFailure(null)
    // 一覧から消えた記録は、手で選んだ組に残さない。対象アプリが再起動すると id は振り直され、別の記録を指してしまう。
    const ids = new Set(data.map((x) => x.id))
    const alive = (id: number | null) => (id !== null && ids.has(id) ? id : null)
    setManual((m) => {
      if (m === null) return m
      const [baseId, targetId] = [alive(m.baseId), alive(m.targetId)]
      if (baseId === m.baseId && targetId === m.targetId) return m
      return baseId === null && targetId === null ? null : { baseId, targetId }
    })
  }, [])

  const reloadList = useCallback(async () => {
    listCtl.current?.abort()
    autoCtl.current?.abort() // 自動の取得が、あとから手動の取得の結果を上書きしない
    const c = new AbortController()
    listCtl.current = c
    const r = await api.fetchRecords(c.signal)
    if (c.signal.aborted) return
    listCtl.current = null // 手動の要求が終わった(自動の取り直しは、進行中の間だけ飛ばす)
    if (r.ok) reflectList(r.data)
    else if (r.failure.type !== 'aborted') setListFailure(r.failure)
  }, [reflectList])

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
      justLoaded.current = true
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
      autoCtl.current?.abort()
    },
    [],
  )

  // 画面が隠れている間は取り直さない。
  useEffect(() => {
    const onChange = () => setVisible(isVisible())
    document.addEventListener('visibilitychange', onChange)
    return () => document.removeEventListener('visibilitychange', onChange)
  }, [])

  /**
   * 状態と一覧を取り直す。結果の文言・選択・比較・開いた内容・スクリプトの作成には触れず、
   * 失敗しても「読込み中…」に戻さない。進行中の手動の取得や、記録の操作の間は飛ばす。
   */
  const autoRefresh = useCallback(async () => {
    if (busyRef.current || (listCtl.current && !listCtl.current.signal.aborted)) return
    autoCtl.current?.abort()
    const c = new AbortController()
    autoCtl.current = c
    const [st, ls] = await Promise.all([api.fetchRecording(c.signal), api.fetchRecords(c.signal)])
    if (c.signal.aborted) return
    autoCtl.current = null
    // 状態の取得の失敗は無視する(一覧の失敗を示す)。
    if (st.ok) {
      const enabled = st.data.enabled
      setStatus((p) => (p.kind === 'ready' && p.enabled === enabled ? p : { kind: 'ready', enabled }))
    }
    if (ls.ok) reflectList(ls.data)
    else if (ls.failure.type !== 'aborted') {
      const f = ls.failure
      setListFailure((p) => (p !== null && sameJson(p, f) ? p : f))
    }
  }, [reflectList])

  const polling = status.kind === 'ready' && status.enabled
  const autoOn = active && polling && visible && auto

  // 条件が外れたら、最初の読込みの直後という扱いは終える(戻ったときはすぐ取り直す)。
  useEffect(() => {
    if (!active || !visible || !auto) justLoaded.current = false
  }, [active, visible, auto])

  // 条件がそろっている間、前の応答が終わってから間隔をあけて取り直す。条件が外れたら止める。
  useEffect(() => {
    if (!autoOn) return
    let stopped = false
    let timer: ReturnType<typeof setTimeout> | undefined
    const tick = async () => {
      justLoaded.current = false
      await autoRefresh()
      if (!stopped) timer = setTimeout(() => void tick(), AUTO_REFRESH_MS)
    }
    if (justLoaded.current) timer = setTimeout(() => void tick(), AUTO_REFRESH_MS)
    else void tick()
    return () => {
      stopped = true
      clearTimeout(timer)
      autoCtl.current?.abort()
      autoCtl.current = null
    }
  }, [autoOn, autoRefresh])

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
    autoCtl.current?.abort() // 操作より前に出した取得の応答で、操作の結果を上書きしない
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
        setManual(null)
        setComparison({ kind: 'idle' })
        setDetail({ kind: 'idle' })
        setMsg({ kind: 'ok', text: `${r.data.removed} 件の記録を消去しました。` })
      } else {
        setMsg({ kind: 'failed', failure: r.failure })
        void reloadList()
      }
    })

  const suggested = suggestPair(records ?? [])
  const { baseId, targetId } = manual ?? suggested ?? { baseId: null, targetId: null }
  const picked = manual !== null
  const usingSuggestion = !picked && suggested !== null
  const canResuggest = picked && suggested !== null && (suggested.baseId !== baseId || suggested.targetId !== targetId)

  // 選択が変わったら、比較中の要求は捨てる(終わった結果は、どの2件のものか示して残す)。
  const dropRunningComparison = () => {
    compareCtl.current?.abort()
    setComparison((s) => (s.kind === 'running' ? { kind: 'idle' } : s))
  }
  // 片方を手で選んだら、もう片方はその時点の選択のまま固定する(以後、一覧が更新されても動かさない)。
  const selectBase = (id: number) => {
    dropRunningComparison()
    setManual({ baseId: id, targetId })
  }
  const selectTarget = (id: number) => {
    dropRunningComparison()
    setManual({ baseId, targetId: id })
  }
  const resuggest = () => {
    dropRunningComparison()
    setManual(null)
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
    picked,
    usingSuggestion,
    canResuggest,
    resuggest,
    comparison,
    detail,
    script,
    auto,
    setAuto,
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
