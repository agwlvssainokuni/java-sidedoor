import type { Failure } from '../types'
import { FailureView } from './FailureView'

export type OpMessage =
  | { kind: 'none' }
  | { kind: 'busy'; text: string }
  | { kind: 'ok'; text: string }
  | { kind: 'failed'; failure: Failure }

/** 登録・解除などの操作結果。スクリーンリーダーにも通知する。 */
export function OpStatus({ message }: { message: OpMessage }) {
  return (
    <div role="status" aria-live="polite" className="op-status">
      {message.kind === 'busy' && <p className="muted">{message.text}</p>}
      {message.kind === 'ok' && <p className="notice ok">{message.text}</p>}
      {message.kind === 'failed' && <FailureView failure={message.failure} />}
    </div>
  )
}
