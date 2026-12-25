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

/** スクロールしたときに、要素と画面の端の間に取る余白(px)。 */
const MARGIN = 12

/**
 * 結果が画面の外に出たときだけ、見える位置までスクロールする。フォーカスは動かさない。
 * - 全体が画面に収まっていれば何もしない。
 * - 下にはみ出していれば、全体が見えるまで。ただし上端が画面の上端(余白付き)を超えない範囲まで。
 * - 上にはみ出していれば、上端が見えるまで戻す。
 */
export function reveal(el: Element | null | undefined): void {
  if (!el) return
  const rect = el.getBoundingClientRect()
  const viewport = window.innerHeight || document.documentElement.clientHeight
  let dy = 0
  if (rect.top < 0) dy = rect.top - MARGIN
  else if (rect.bottom > viewport) dy = Math.max(0, Math.min(rect.bottom - viewport + MARGIN, rect.top - MARGIN))
  if (dy === 0) return
  const reduce = typeof window.matchMedia === 'function' && window.matchMedia('(prefers-reduced-motion: reduce)').matches
  window.scrollBy({ top: dy, behavior: reduce ? 'auto' : 'smooth' })
}
