import type { Failure } from '../types'
import { ExceptionView } from './ExceptionView'

/** 通信・HTTP のエラーを種類ごとに表示する。 */
export function FailureView({ failure }: { failure: Failure }) {
  switch (failure.type) {
    case 'aborted':
      return null
    case 'network':
      return (
        <div className="notice error">
          <strong>通信エラー</strong>
          <p>サーバへ接続できませんでした。{failure.message}</p>
        </div>
      )
    case 'unauthorized':
      return (
        <div className="notice error">
          <strong>認証が必要です(401)</strong>
          <p>
            {failure.error?.message ??
              '認証に失敗しました。ページを再読込みして、利用者名とパスワードを入力し直してください。'}
          </p>
        </div>
      )
    case 'not-json':
      return (
        <div className="notice error">
          <strong>JSON ではない応答(HTTP {failure.status})</strong>
          <p>API ではないサーバの応答の可能性があります。接続先を確認してください。</p>
          {failure.snippet && <pre className="mono snippet">{failure.snippet}</pre>}
        </div>
      )
    case 'http': {
      const { code, message, candidates, exception } = failure.error
      return (
        <div className="notice error">
          <strong>
            <span className="mono">{code}</span>(HTTP {failure.status})
          </strong>
          <p>{message}</p>
          {candidates && candidates.length > 0 && (
            <>
              <p className="sub">候補</p>
              <ul className="candidates mono">
                {candidates.map((c) => (
                  <li key={c}>{c}</li>
                ))}
              </ul>
            </>
          )}
          {exception && <ExceptionView exception={exception} />}
        </div>
      )
    }
  }
}

/** CLASS_NOT_FOUND など、入力欄の近くに出す短い文言。 */
export function failureSummary(failure: Failure): string {
  switch (failure.type) {
    case 'http':
      return `${failure.error.code}: ${failure.error.message}`
    case 'unauthorized':
      return '認証が必要です(401)'
    case 'not-json':
      return `JSON ではない応答です(HTTP ${failure.status})`
    case 'network':
      return `通信エラー: ${failure.message}`
    case 'aborted':
      return ''
  }
}
