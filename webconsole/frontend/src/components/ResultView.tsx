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

import type { Failure, InvokeResponse } from '../types'
import { simpleClassName, toShortMethod } from '../targets'
import { ExceptionView } from './ExceptionView'
import { FailureView } from './FailureView'

export type ResultState =
  | { kind: 'idle' }
  | { kind: 'running' }
  | { kind: 'done'; response: InvokeResponse }
  | { kind: 'failed'; failure: Failure }

/** 結果の表示。value は精度が落ちるため使わず、text を表示する。 */
export function ResultView({ result }: { result: ResultState }) {
  return (
    <section className="result" aria-label="結果">
      <div role="status" aria-live="polite">
        {result.kind === 'idle' && <p className="muted">まだ実行していません。</p>}
        {result.kind === 'running' && <p className="muted">実行中…</p>}
        {result.kind === 'failed' && <FailureView failure={result.failure} />}
        {result.kind === 'done' && <Done response={result.response} />}
      </div>
    </section>
  )
}

function Done({ response }: { response: InvokeResponse }) {
  const target = `${simpleClassName(response.className)}#${toShortMethod(response.method)}`
  if (response.outcome === 'RETURNED') {
    return (
      <>
        <p className="result-head">
          <span className="badge ok">戻り値</span>
          <span className="mono muted">{target}</span>
        </p>
        {response.type && (
          <p className="sub">
            型: <span className="mono">{response.type}</span>
          </p>
        )}
        <pre className="mono value">{response.text}</pre>
        {response.serializationError && (
          <div className="notice warn">
            <strong>戻り値を JSON にできませんでした</strong>
            <p>上の表示は toString() の結果です。</p>
            <ExceptionView exception={response.serializationError} />
          </div>
        )}
      </>
    )
  }
  return (
    <>
      <p className="result-head">
        <span className="badge ng">例外</span>
        <span className="mono muted">{target}</span>
      </p>
      <p className="sub">呼び出したメソッドが例外を投げました。</p>
      <ExceptionView exception={response.exception} />
    </>
  )
}
