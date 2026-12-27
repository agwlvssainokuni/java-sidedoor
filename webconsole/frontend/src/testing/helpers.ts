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

import { act, fireEvent, screen } from '@testing-library/react'
import type userEvent from '@testing-library/user-event'

// 画面のテストが共通で使う道具。本体からは import しない(配布物に入らない)。

export type User = ReturnType<typeof userEvent.setup>

/** 本物と同じ形にしたい応答では、json<Comparison>(200, …) のように、本体の型を付ける。 */
export const json = <T = unknown>(status: number, body: T) =>
  new Response(JSON.stringify(body), { status, headers: { 'Content-Type': 'application/json' } })

/** 手で解く約束。応答を遅らせたい所で、gate に p を渡し、release() で進める。 */
export const deferred = () => {
  let release!: () => void
  const p = new Promise<void>((r) => (release = r))
  return { p, release }
}

/** 実時間で少し待つ。effect が動いたあとに、余分に動かないことまで見るときにも使う。 */
export const settle = () => act(async () => { await new Promise((r) => setTimeout(r, 25)) })

/** 別のウィンドウから戻る。 */
export const focusWindow = () => window.dispatchEvent(new Event('focus'))

/** 偽の時間(setTimeout だけ)のもとで、応答の処理を進める。 */
export const flush = () =>
  act(async () => {
    for (let i = 0; i < 3; i++) await new Promise((r) => setImmediate(r))
  })

/** 偽の時間を ms だけ進め、応答の処理を進める。 */
export const tick = (ms: number) =>
  act(async () => {
    await vi.advanceTimersByTimeAsync(ms)
    for (let i = 0; i < 3; i++) await new Promise((r) => setImmediate(r))
  })

/** setTimeout だけを偽物にする(応答の処理は実時間のまま)。userEvent は偽物の間は使えない。 */
export const useTimers = () => vi.useFakeTimers({ toFake: ['setTimeout', 'clearTimeout'] })

/** 打鍵と同じ inputType の input イベントを送る(inputType なしは、候補の選択として即座に確定する)。 */
export const typeClass = (v: string) => {
  const el = screen.getByLabelText('クラス') as HTMLInputElement
  Object.getOwnPropertyDescriptor(HTMLInputElement.prototype, 'value')!.set!.call(el, v)
  fireEvent(el, new InputEvent('input', { bubbles: true, inputType: 'insertText' }))
}

/** 画面の表示状態を変えて、visibilitychange を送る。 */
export const setVisibility = (state: 'visible' | 'hidden') => {
  Object.defineProperty(document, 'visibilityState', { configurable: true, get: () => state })
  act(() => {
    document.dispatchEvent(new Event('visibilitychange'))
  })
}
/** setVisibility で差し替えた表示状態を、元に戻す。 */
export const resetVisibility = () => {
  delete (document as { visibilityState?: unknown }).visibilityState
}

export const cls = () => screen.getByLabelText('クラス')
export const meth = () => screen.getByLabelText('メソッド')
export const panel = () => document.getElementById('op-panel-stub')!
export const list = () => screen.getByRole('region', { name: 'スタブ一覧' })
export const stubEditor = () => screen.getByRole('textbox', { name: '戻り値のスクリプト' })
