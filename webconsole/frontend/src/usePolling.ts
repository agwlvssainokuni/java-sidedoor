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

import { useEffect, useEffectEvent, useRef, useState } from 'react'
import type { Failure } from './types'
import { useLatest } from './useLatest'
import { useVisible } from './useVisible'

interface Polling<T> {
  /** 利用者が見ているか。見ていない間があれば、戻ったときにすぐ取り直す。画面が隠れている間は、いつも見ていないものとする。 */
  watching?: boolean
  /** 取り直す意味があるか。なければ止める。 */
  enabled?: boolean
  /** 最後の取得の失敗。401 では、取り直すたびにブラウザが認証を求めるので止める。手動の取得が成功すれば再開する。 */
  failure: Failure | null
  /** 間隔(ミリ秒)。前の応答が終わってから数える。 */
  intervalMs: number
  /** 手動の取得や、内容を変える操作の最中か。その回の取り直しは飛ばす。 */
  busy: () => boolean
  send: (signal: AbortSignal) => Promise<T>
  show: (response: T) => void
}

/**
 * 自動の取り直し。画面が見えている間、一定の間隔で取り直す。別のウィンドウから戻ったときは、すぐに取り直す。
 * 条件が外れたら止め、待っている要求も中断する。最初の取得と手動の取得は、使う側が行い、終えたら loaded を呼ぶ。
 */
export function usePolling<T>({ watching = true, enabled = true, failure, intervalMs, busy, send, show }: Polling<T>) {
  const visible = useVisible()
  const req = useLatest()
  // 直前に取得したか。すぐには取り直さない(二重に要求しないため)。
  const fresh = useRef(true)

  const seen = watching && visible
  useEffect(() => {
    if (!seen) fresh.current = false
  }, [seen])

  const refresh = useEffectEvent(async () => {
    if (busy()) return
    const r = await req.run(send)
    if (r !== undefined) show(r)
  })

  const on = seen && enabled && failure?.type !== 'unauthorized'
  useEffect(() => {
    if (!on) return
    let stopped = false
    let timer: ReturnType<typeof setTimeout> | undefined
    const tick = async () => {
      clearTimeout(timer)
      fresh.current = false
      await refresh()
      if (!stopped) timer = setTimeout(() => void tick(), intervalMs)
    }
    // フォーカスを得たらすぐ取り直し、間隔を数え直す。取得の最中なら、その応答を待つ。
    const onFocus = () => {
      if (!req.running) void tick()
    }
    window.addEventListener('focus', onFocus)
    if (fresh.current) timer = setTimeout(() => void tick(), intervalMs)
    else void tick()
    return () => {
      stopped = true
      clearTimeout(timer)
      window.removeEventListener('focus', onFocus)
      req.cancel()
    }
  }, [on, intervalMs, req])

  const [control] = useState(() => ({
    /** 待っている自動の取得を捨てる。手動の取得や操作の結果を、それより前に出した取得の応答で上書きしない。 */
    cancel: () => req.cancel(),
    /** 使う側で取得し終えた。 */
    loaded: () => {
      fresh.current = true
    },
  }))
  return control
}
