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

import { useEffect, useState } from 'react'
import { fetchConsoleTarget } from './api'

/** タブの幅が狭くても見分けられるよう、ホストとポートと(あれば)パスを先に置く。URL として読めなければ null。 */
export function titleOf(url: string): string | null {
  try {
    const { host, pathname } = new URL(url)
    return `${host}${pathname === '/' ? '' : pathname} - sidedoor`
  } catch {
    return null
  }
}

/**
 * このコンソールがつないでいる対象アプリの URL を、画面を開いたときに1回だけ取り、題名にも示す。
 * 取得できなくても、ほかの機能の妨げにならないよう、何も示さない(null)。
 */
export function useConsoleTarget(): string | null {
  const [url, setUrl] = useState<string | null>(null)

  useEffect(() => {
    const c = new AbortController()
    void fetchConsoleTarget(c.signal).then((r) => {
      if (!c.signal.aborted && r.ok) setUrl(r.data.url)
    })
    return () => c.abort()
  }, [])

  useEffect(() => {
    const title = url === null ? null : titleOf(url)
    if (title === null) return
    const before = document.title
    document.title = title
    return () => {
      document.title = before
    }
  }, [url])

  return url
}
