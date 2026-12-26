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

import { renderHook } from '@testing-library/react'
import { deferred } from './testing/helpers'
import { Latest, useLatest } from './useLatest'

describe('Latest', () => {
  it('新しい要求を出すと、前の要求を中断し、応答が届いても捨てる', async () => {
    const latest = new Latest()
    const [first, second] = [deferred(), deferred()]
    let signal: AbortSignal | undefined
    const a = latest.run(async (s) => { signal = s; await first.p; return 'a' })
    const b = latest.run(async () => { await second.p; return 'b' })
    expect(signal!.aborted).toBe(true)
    first.release()
    expect(await a).toBeUndefined()
    expect(latest.running).toBe(true) // 捨てた応答で、新しい要求が終わったことにしない
    second.release()
    expect(await b).toBe('b')
    expect(latest.running).toBe(false)
  })

  it('要求を出したら、その場で待っている状態になり、取り消すと戻る', async () => {
    const latest = new Latest()
    const { p, release } = deferred()
    const a = latest.run(async () => { await p; return 'a' })
    expect(latest.running).toBe(true)
    latest.cancel()
    expect(latest.running).toBe(false)
    release()
    expect(await a).toBeUndefined()
  })

  it('部品が消えたら、待っている要求を中断する。描き直しでは同じものを使う', () => {
    const { result, rerender, unmount } = renderHook(() => useLatest())
    const latest = result.current
    let signal: AbortSignal | undefined
    void latest.run((s) => { signal = s; return new Promise(() => {}) })
    rerender()
    expect(result.current).toBe(latest)
    expect(signal!.aborted).toBe(false)
    unmount()
    expect(signal!.aborted).toBe(true)
  })
})
