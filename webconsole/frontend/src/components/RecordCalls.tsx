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

import type { CSSProperties } from 'react'
import { isReplaced, shortName, startedTransaction } from '../recording'
import { toShortMethod } from '../targets'
import type { DifferenceSide, RecordCall, RecordDetail } from '../types'
import { Button } from './Button'
import { ClassName } from './ClassName'
import { ExceptionMessage } from './ExceptionMessage'
import { ScriptButton } from './ScriptButton'
import type { ScriptOps } from './ScriptButton'

/** 呼出し1件の値(引数と、結果か例外)。比較の片側にも使う。部分的な項目も受け付ける。 */
export function CallValues({ call }: { call: Partial<RecordCall> }) {
  return (
    <dl className="values">
      {call.arguments && (
        <>
          <dt>引数</dt>
          <dd className="mono">{call.arguments.length === 0 ? 'なし' : call.arguments.join(', ')}</dd>
        </>
      )}
      {call.outcome === 'THREW' && (
        <>
          <dt>例外</dt>
          <dd className="mono exception-type">
            {call.exception?.type}
            <ExceptionMessage message={call.exception?.message} />
          </dd>
        </>
      )}
      {call.outcome === 'RETURNED' && (
        <>
          <dt>戻り値</dt>
          <dd className="mono">{call.result ?? '(なし)'}</dd>
        </>
      )}
    </dl>
  )
}

/** 比較の片側。呼出しがなければ、その旨を示す。 */
export function SideView({ title, side }: { title: string; side?: DifferenceSide }) {
  return (
    <div className="side-view">
      <div className="side-title">{title}</div>
      {side ? (
        <>
          {side.method && <div className="mono wrap">{shortName(side.className, side.method)}</div>}
          <CallValues call={side} />
        </>
      ) : (
        <p className="muted">この側には呼出しがありません。</p>
      )}
    </div>
  )
}

/** 1件の内容。呼出しを、入れ子の深さが分かる形で並べる。 */
export function RecordCalls({
  detail,
  script,
  onPrepare,
}: {
  detail: RecordDetail
  script: ScriptOps
  onPrepare: (className: string, method: string) => void
}) {
  return (
    <>
      {detail.exception && (
        <p className="mono wrap exception-type">
          {detail.exception.type}
          {/* 原因を調べる入口なので畳まない。下の各呼出しでは、同じ例外が並ぶので畳む。 */}
          {detail.exception.message && <span className="exception-message">{`: ${detail.exception.message}`}</span>}
        </p>
      )}
      {detail.truncated && (
        <p className="notice warn">呼出しが多すぎたため、途中までです。後ろの呼出しは記録されていません。</p>
      )}
      <ol className="calls">
        {detail.calls.map((c) => (
          <li key={c.index} style={{ '--depth': c.depth } as CSSProperties}>
            <div className="call-head">
              <span className="mono call-name">{toShortMethod(c.method)}</span>
              {startedTransaction(c) && <span className="badge info">トランザクションを開始</span>}
              {c.transactionInside && <span className="badge info">中でトランザクションを開始</span>}
              {isReplaced(c) ? (
                <span className="badge warn">スタブで差し替え</span>
              ) : (
                c.stubbed && <span className="badge off">スタブから元の処理</span>
              )}
              {c.rolledBack && <span className="badge warn">更新を取り消し</span>}
              <Button
                className="small"
                onClick={() => onPrepare(c.className, c.method)}
                aria-label={`スタブを用意: ${shortName(c.className, c.method)}`}
              >
                スタブを用意
              </Button>
              <ScriptButton
                ops={script}
                scriptKey={`call-${c.index}`}
                id={detail.id}
                call={c.index}
                label="同じ結果のスタブを用意"
                name={shortName(c.className, c.method)}
              />
            </div>
            <div className="mono call-class"><ClassName name={c.className} /></div>
            <CallValues call={c} />
            {c.transaction && !startedTransaction(c) && (
              <div className="call-tx muted">トランザクション: <span className="mono">{c.transaction}</span></div>
            )}
          </li>
        ))}
      </ol>
    </>
  )
}
