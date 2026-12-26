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

import type { ExceptionInfo } from '../types'

/**
 * 例外の型・メッセージ・原因の連鎖。スタックトレースは開閉できる。
 *
 * shown は、すぐ上に出したエラーのメッセージ。先頭の例外のメッセージがその中にあれば、繰り返さない。
 */
export function ExceptionView({ exception, shown }: { exception: ExceptionInfo; shown?: string }) {
  const repeated = exception.message !== undefined && shown?.includes(exception.message.trim())
  const chain: ExceptionInfo[] = []
  const seen = new Set<ExceptionInfo>()
  for (let e: ExceptionInfo | undefined = exception; e && !seen.has(e); e = e.cause) {
    seen.add(e)
    chain.push(e)
  }
  return (
    <ol className="exception-chain">
      {chain.map((e, i) => (
        <li key={i}>
          <div className="exception-head">
            {i > 0 && <span className="caused-by">原因: </span>}
            <span className="exception-type mono">{e.type}</span>
          </div>
          {e.message !== undefined && !(i === 0 && repeated) && <div className="exception-message mono">{e.message}</div>}
          {e.stackTrace && e.stackTrace.length > 0 && (
            <details>
              <summary>スタックトレース({e.stackTrace.length}行)</summary>
              <pre className="mono stack">{e.stackTrace.join('\n')}</pre>
            </details>
          )}
        </li>
      ))}
    </ol>
  )
}
