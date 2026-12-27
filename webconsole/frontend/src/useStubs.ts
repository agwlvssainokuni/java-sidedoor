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
import type { RefObject } from 'react'
import * as api from './api'
import { sameJson } from './sameJson'
import { stubKey } from './targets'
import type { Failure, NewStub, StubInfo, StubList } from './types'
import { useLatest } from './useLatest'
import { useVisible } from './useVisible'

/** スタブ一覧を自動で取り直す間隔(ミリ秒)。前の応答が終わってから数える。 */
export const STUBS_REFRESH_MS = 5000

export const keyOf = (s: NewStub) => stubKey(s.className, s.method, s.name)

/** 一覧に、同じスタブが同じスクリプトで残っているか。 */
const kept = (list: StubInfo[], s: StubInfo) => list.some((x) => keyOf(x) === keyOf(s) && x.script === s.script)

/**
 * スタブ一覧の取得と、自動の取り直し。画面が見えている間、CLI などでの登録・解除を取り込む。
 * busyRef が立っている間(登録・解除の最中)と手動の取得の間は、自動の取得を飛ばす。
 */
export function useStubs(busyRef: RefObject<boolean>) {
  const [stubs, setStubs] = useState<StubInfo[]>([])
  /** 一度でも取得できたか。失敗している間の stubs は、最後に取得できたときのもの。 */
  const [loaded, setLoaded] = useState(false)
  const [failure, setFailure] = useState<Failure | null>(null)
  /** 対象アプリに組み込んだ core の版。分からないか、まだ取得できていなければ null。 */
  const [coreVersion, setCoreVersion] = useState<string | null>(null)
  // 登録し直されるまで持つ、対象アプリの再起動で失われたスタブ。
  const [lost, setLost] = useState<StubInfo[]>([])
  // 取得に失敗している間も、前に取得できた起動の時刻と一覧を覚えておく。
  const startedAt = useRef<string | null>(null)
  const known = useRef(stubs)
  useEffect(() => {
    known.current = stubs
  }, [stubs])
  const manualReq = useLatest()
  const autoReq = useLatest()
  // 直前に取得した直後は、すぐには取り直さない(最初の取得や、手動の取得と二重に要求しないため)。
  const fresh = useRef(true)
  const visible = useVisible()

  const show = useCallback((data: StubList) => {
    // 最初の取得では、比べる前の時刻がないので、再起動とはみなさない。
    if (startedAt.current !== null && startedAt.current !== data.startedAt) {
      // 前に失われたものも持ち続ける。起動時に登録されて同じ内容で残っているものは、失われていない。
      const gone = known.current.filter((s) => !kept(data.stubs, s))
      setLost((p) => [...new Map([...p, ...gone].filter((s) => !kept(data.stubs, s)).map((s) => [keyOf(s), s])).values()])
    }
    startedAt.current = data.startedAt
    setCoreVersion(data.version ?? null)
    setFailure(null)
    setLoaded(true)
    setStubs((p) => (sameJson(p, data.stubs) ? p : data.stubs))
  }, [])
  /** 登録し直したか、利用者が登録したスタブを、失われたものから除く。 */
  const dropLost = useCallback((keys: string[]) => setLost((p) => (p.some((s) => keys.includes(keyOf(s))) ? p.filter((s) => !keys.includes(keyOf(s))) : p)), [])
  const clearLost = useCallback(() => setLost((p) => (p.length > 0 ? [] : p)), [])
  const fail = useCallback((f: Failure) => setFailure((p) => (p !== null && sameJson(p, f) ? p : f)), [])

  /**
   * 手動の取得。自動の取得は捨てる。成功すれば、401 で止まっていた自動の取得も再開する。
   *
   * @return 取得できたら true。失敗したか、後の取得に取って代わられたら false
   */
  const reload = useCallback(async () => {
    autoReq.cancel()
    const r = await manualReq.run(api.fetchStubs)
    if (!r) return false
    if (r.ok) {
      show(r.data)
      fresh.current = true
    } else fail(r.failure)
    return r.ok
  }, [manualReq, autoReq, show, fail])

  /** 自動の取得。失敗しても前の一覧を残し、「読込み中…」に戻さない。 */
  const autoRefresh = useCallback(async () => {
    if (busyRef.current || manualReq.running || autoReq.running) return
    const r = await autoReq.run(api.fetchStubs)
    if (!r) return
    if (r.ok) show(r.data)
    else fail(r.failure)
  }, [busyRef, manualReq, autoReq, show, fail])

  /** 進行中の自動の取得を捨てる。操作より前に出した取得の応答で、操作の結果を上書きしない。 */
  const dropAuto = useCallback(() => autoReq.cancel(), [autoReq])

  useEffect(() => {
    void reload()
  }, [reload])

  // 隠れたら、戻ったときはすぐ取り直す。
  useEffect(() => {
    if (!visible) fresh.current = false
  }, [visible])

  // 401 では、取り直すたびにブラウザが認証を求めるので止める。手動の取得が成功すれば再開する。
  const autoOn = visible && failure?.type !== 'unauthorized'

  useEffect(() => {
    if (!autoOn) return
    let stopped = false
    let timer: ReturnType<typeof setTimeout> | undefined
    let latest = 0
    const tick = async () => {
      clearTimeout(timer)
      fresh.current = false
      const mine = ++latest
      await autoRefresh()
      if (!stopped && mine === latest) timer = setTimeout(() => void tick(), STUBS_REFRESH_MS)
    }
    // フォーカスを得たらすぐ取り直し、間隔を数え直す。取得の最中なら、その応答を待つ。
    const onFocus = () => {
      if (!autoReq.running) void tick()
    }
    window.addEventListener('focus', onFocus)
    if (fresh.current) timer = setTimeout(() => void tick(), STUBS_REFRESH_MS)
    else void tick()
    return () => {
      stopped = true
      clearTimeout(timer)
      window.removeEventListener('focus', onFocus)
      dropAuto()
    }
  }, [autoOn, autoReq, autoRefresh, dropAuto])

  return { stubs, setStubs, loaded, failure, coreVersion, lost, dropLost, clearLost, reload, dropAuto }
}
