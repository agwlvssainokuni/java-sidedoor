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
import userEvent from '@testing-library/user-event'
import { App } from '../App'
import { installFakeServer } from '../testing/fakeServer'
import { json } from '../testing/helpers'
import { ErrorBoundary } from './ErrorBoundary'

describe('ErrorBoundary', () => {
  afterEach(() => {
    vi.unstubAllGlobals()
    vi.restoreAllMocks()
  })

  it('版の違う core の応答で描けなくなっても、真っ白にせず、版をそろえる案内を示す', async () => {
    vi.spyOn(console, 'error').mockImplementation(() => {}) // React が、受け止めたエラーも出す
    const server = installFakeServer()
    // 引数の目印(inputs)のない、古い core の記録。
    const old = (id: number, status: number) => ({
      id, startedAt: '2026-12-24T10:00:00+09:00', request: 'POST /', status, callCount: 1,
      firstCall: { className: 'app.Svc', method: 'a()', arguments: [] },
    })
    server.handlers['GET /recording'] = () => json(200, { enabled: false, masked: [] })
    server.handlers['GET /records'] = () => json(200, { records: [old(2, 500), old(1, 200)] })
    render(<ErrorBoundary><App /></ErrorBoundary>)
    await userEvent.setup().click(screen.getByRole('tab', { name: '記録' }))
    expect(await screen.findByRole('alert')).toHaveTextContent('対象アプリの core と Web コンソールの版が合っていない')
  })

  it('描けていれば、何も加えない', () => {
    const { container } = render(<ErrorBoundary>本文</ErrorBoundary>)
    expect(container.innerHTML).toBe('本文')
  })
})
