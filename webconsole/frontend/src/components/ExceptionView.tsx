import type { ExceptionInfo } from '../types'

/** 例外の型・メッセージ・原因の連鎖。スタックトレースは開閉できる。 */
export function ExceptionView({ exception }: { exception: ExceptionInfo }) {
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
          {e.message !== undefined && <div className="exception-message mono">{e.message}</div>}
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
