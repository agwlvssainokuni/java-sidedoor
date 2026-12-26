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

import { render, screen } from '@testing-library/react'
import type { StubInfo } from '../types'
import { StubList } from './StubList'

const stub = (runs?: number, replaced?: number): StubInfo => ({
  className: 'app.Svc',
  method: 'a()',
  script: '1',
  ...(runs === undefined ? {} : { runs }),
  ...(replaced === undefined ? {} : { replaced }),
})

function show(s: StubInfo): string {
  render(
    <StubList
      stubs={[s]}
      loaded
      failure={null}
      busy={false}
      onSelect={() => {}}
      onRemove={() => {}}
      onClear={() => {}}
      onReload={() => {}}
    />,
  )
  return screen.getByRole('listitem').textContent ?? ''
}

describe('StubList の動いた回数', () => {
  it.each([
    ['まだ動いていない', stub(0, 0), 'まだ動いていません'],
    ['差し替えた回数が分からない', stub(3), '3回動きました'],
    ['すべて差し替えた', stub(2, 2), '2回動き、結果を差し替えました'],
    ['1つも差し替えていない', stub(2, 0), '2回動きましたが、結果は差し替えていません'],
    ['一部を差し替えた', stub(5, 2), '5回動き、うち2回は結果を差し替えました'],
  ])('%s', (_name, s, text) => {
    expect(show(s)).toContain(text)
  })

  it('回数が分からない古い対象アプリでは何も出さない', () => {
    expect(show(stub())).not.toMatch(/動/)
  })
})
