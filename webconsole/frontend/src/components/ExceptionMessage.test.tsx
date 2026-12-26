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

import { render, screen, waitFor } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { ExceptionMessage } from './ExceptionMessage'

const LONG = 'x'.repeat(250)

describe('ExceptionMessage', () => {
  it('同じメッセージで描き直しても開いたまま。別のメッセージに替わったら畳んだ状態に戻る', async () => {
    const user = userEvent.setup()
    const { rerender } = render(<ExceptionMessage message={LONG} />)
    await user.click(screen.getByRole('button', { name: '例外の全文を表示' }))
    await waitFor(() => expect(screen.getByRole('button')).toHaveAttribute('aria-expanded', 'true'))
    rerender(<ExceptionMessage message={`${LONG}`} />)
    expect(screen.getByRole('button')).toHaveAttribute('aria-expanded', 'true')
    rerender(<ExceptionMessage message={`${LONG}y`} />)
    await waitFor(() => expect(screen.getByRole('button')).toHaveAttribute('aria-expanded', 'false'))
  })

  it('メッセージがないときは何も出さない', () => {
    const { container } = render(<ExceptionMessage />)
    expect(container).toBeEmptyDOMElement()
  })
})
