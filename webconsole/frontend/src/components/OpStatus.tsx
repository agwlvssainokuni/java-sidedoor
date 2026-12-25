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

import type { Failure } from '../types'
import { FailureView } from './FailureView'

export type OpMessage =
  | { kind: 'none' }
  | { kind: 'busy'; text: string }
  | { kind: 'ok'; text: string }
  | { kind: 'warn'; text: string }
  | { kind: 'failed'; failure: Failure }

/** 入れたスクリプトの、もう一方の形。切り替えると、いまの形が「もう一方」になる。 */
export interface ScriptAlt {
  script: string
  message: OpMessage
  /** 切り替えた先が、引数によらず返す形か */
  unconditional: boolean
}

/** 登録・解除などの操作結果。スクリーンリーダーにも通知する。 */
export function OpStatus({ message }: { message: OpMessage }) {
  return (
    <div role="status" aria-live="polite" className="op-status">
      {message.kind === 'busy' && <p className="muted">{message.text}</p>}
      {(message.kind === 'ok' || message.kind === 'warn') && <p className={`notice ${message.kind}`}>{message.text}</p>}
      {message.kind === 'failed' && <FailureView failure={message.failure} />}
    </div>
  )
}
