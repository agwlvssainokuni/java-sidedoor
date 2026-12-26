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
import { ExceptionView } from './ExceptionView'

/** sidedoor が返したものではない 404 か。sidedoor の API なら、知らないパスでも code を付けて返す。 */
const isApiMissing = (failure: Failure) =>
  (failure.type === 'not-json' && failure.status === 404) ||
  (failure.type === 'http' && failure.status === 404 && failure.error.code === 'UNKNOWN')

/** 対象アプリの core が、この Web コンソールの使う API のパスを知らないか。 */
const isVersionMismatch = (failure: Failure) =>
  failure.type === 'http' && failure.status === 404 && failure.error.code === 'PATH_NOT_FOUND'

const VERSION_MISMATCH = '対象アプリの core と Web コンソールの版が合っていません'

/** 通信・HTTP のエラーを種類ごとに表示する。 */
export function FailureView({ failure }: { failure: Failure }) {
  if (isVersionMismatch(failure)) {
    return (
      <div className="notice error">
        <strong>{VERSION_MISMATCH}</strong>
        <p>対象アプリの core を、この Web コンソールと同じ版にしてください。</p>
      </div>
    )
  }
  if (isApiMissing(failure)) {
    return (
      <div className="notice error">
        <strong>対象アプリに sidedoor の API が見つかりません(HTTP 404)</strong>
        <p>
          Web コンソールに設定した対象アプリの URL(コンテキストパスを含む)と、対象アプリに core を組み込んで起動しているかを確かめてください。
        </p>
      </div>
    )
  }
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
          {/* 構文の誤りは、該当の場所を次の行の ^ で示すので、改行と桁を保つ。 */}
          <p className={message.includes('\n') ? 'failure-message mono' : 'failure-message'}>{message}</p>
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
          {exception && <ExceptionView exception={exception} shown={message} />}
        </div>
      )
    }
  }
}

/** CLASS_NOT_FOUND など、入力欄の近くに出す短い文言。 */
export function failureSummary(failure: Failure): string {
  if (isVersionMismatch(failure)) return VERSION_MISMATCH
  if (isApiMissing(failure)) return '対象アプリに sidedoor の API が見つかりません(HTTP 404)'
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
