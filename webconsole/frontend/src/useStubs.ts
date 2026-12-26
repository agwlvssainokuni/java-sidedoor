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
import type { Failure, StubInfo } from './types'
import { useVisible } from './useVisible'

/** スタブ一覧を自動で取り直す間隔(ミリ秒)。前の応答が終わってから数える。 */
export const STUBS_REFRESH_MS = 5000

const definition = ({ className, method, script }: StubInfo) => [className, method, script]

/**
 * スタブ一覧の取得と、自動の取り直し。画面が見えている間、CLI などでの登録・解除を取り込む。
 * busyRef が立っている間(登録・解除の最中)と手動の取得の間は、自動の取得を飛ばす。
 * 自動か手動かによらず、取得で登録の内容が変わったら onChange を呼ぶ(操作のあとの取得で、外からの変更が見つかることもある)。
 */
export function useStubs(busyRef: RefObject<boolean>, onChange: () => void) {
  const [stubs, setStubs] = useState<StubInfo[]>([])
  const [loaded, setLoaded] = useState(false)
  const [failure, setFailure] = useState<Failure | null>(null)
  const stubsRef = useRef<StubInfo[]>([])
  const manualCtl = useRef<AbortController | null>(null)
  const autoCtl = useRef<AbortController | null>(null)
  // 直前に取得した直後は、すぐには取り直さない(最初の取得や、手動の取得と二重に要求しないため)。
  const fresh = useRef(true)
  const onChangeRef = useRef(onChange)
  onChangeRef.current = onChange
  const visible = useVisible()

  const show = useCallback((data: StubInfo[]) => {
    setFailure(null)
    setLoaded(true)
    const prev = stubsRef.current
    if (sameJson(prev, data)) return
    stubsRef.current = data
    setStubs(data)
    // 動いた回数は、呼ばれるたびに変わる。それだけなら、登録状況は変わっていない。
    if (!sameJson(prev.map(definition), data.map(definition))) onChangeRef.current()
  }, [])
  const fail = useCallback((f: Failure) => setFailure((p) => (p !== null && sameJson(p, f) ? p : f)), [])

  /** 手動の取得。自動の取得は捨てる。成功すれば、401 で止まっていた自動の取得も再開する。 */
  const reload = useCallback(async () => {
    manualCtl.current?.abort()
    autoCtl.current?.abort()
    autoCtl.current = null
    const c = new AbortController()
    manualCtl.current = c
    const r = await api.fetchStubs(c.signal)
    if (c.signal.aborted) return
    manualCtl.current = null
    if (r.ok) {
      show(r.data)
      fresh.current = true
    } else if (r.failure.type !== 'aborted') {
      fail(r.failure)
      setLoaded(true)
    }
  }, [show, fail])

  /** 自動の取得。失敗しても前の一覧を残し、「読込み中…」に戻さない。 */
  const autoRefresh = useCallback(async () => {
    if (busyRef.current || manualCtl.current || autoCtl.current) return
    const c = new AbortController()
    autoCtl.current = c
    const r = await api.fetchStubs(c.signal)
    if (c.signal.aborted) return
    autoCtl.current = null
    if (r.ok) show(r.data)
    else if (r.failure.type !== 'aborted') fail(r.failure)
  }, [busyRef, show, fail])

  /** 進行中の自動の取得を捨てる。操作より前に出した取得の応答で、操作の結果を上書きしない。 */
  const dropAuto = useCallback(() => {
    autoCtl.current?.abort()
    autoCtl.current = null
  }, [])

  useEffect(() => {
    void reload()
    return () => {
      manualCtl.current?.abort()
      autoCtl.current?.abort()
    }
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
      if (!autoCtl.current) void tick()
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
  }, [autoOn, autoRefresh, dropAuto])

  return { stubs, loaded, failure, reload, dropAuto }
}
