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

import { render } from '@testing-library/react'
import { ClassName, MethodName } from './ClassName'

describe('MethodName', () => {
  it('文字は変えずに、引数の区切りの後で折り返せるようにする', () => {
    const { container } = render(<MethodName name="add(BigDecimal,BigDecimal)" />)
    expect(container.innerHTML).toBe('add(BigDecimal,<wbr>BigDecimal)')
  })
})

describe('ClassName', () => {
  it('文字は変えずに、パッケージの区切りの後で折り返せるようにする', () => {
    const { container } = render(<ClassName name="app.shop.PaymentGateway" />)
    expect(container).toHaveTextContent(/^app\.shop\.PaymentGateway$/)
    expect(container.innerHTML).toBe('app.<wbr>shop.<wbr>PaymentGateway')
  })

  it('パッケージのないクラスはそのまま出す', () => {
    const { container } = render(<ClassName name="Top" />)
    expect(container.innerHTML).toBe('Top')
  })
})
