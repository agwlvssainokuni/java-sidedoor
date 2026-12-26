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
import type { Failure } from '../types'
import { failureSummary, FailureView } from './FailureView'

describe('core と Web コンソールの版が合っていないとき', () => {
  const failure: Failure = { type: 'http', status: 404, error: { code: 'PATH_NOT_FOUND', message: 'no such path' } }

  it('見出しと、同じ版にする案内を示す', () => {
    render(<FailureView failure={failure} />)
    expect(screen.getByText('対象アプリの core と Web コンソールの版が合っていません')).toBeInTheDocument()
    expect(screen.getByText('対象アプリの core を、この Web コンソールと同じ版にしてください。')).toBeInTheDocument()
    expect(screen.queryByText(/PATH_NOT_FOUND/)).not.toBeInTheDocument()
  })

  it('要約も同じ見出しにする。ほかの 404(RECORD_NOT_FOUND など)は、そのまま示す', () => {
    expect(failureSummary(failure)).toBe('対象アプリの core と Web コンソールの版が合っていません')
    expect(failureSummary({ type: 'http', status: 404, error: { code: 'RECORD_NOT_FOUND', message: 'm' } })).toBe('RECORD_NOT_FOUND: m')
  })
})
