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

import { useMemo } from 'react'
import { findContinuations } from '../continuation'

/** 行末の ; の付け忘れの注意。わざと続けていることもあるので、実行や登録は止めない。 */
export function ContinuationNotice({ script }: { script: string }) {
  const found = useMemo(() => findContinuations(script), [script])
  return (
    <div aria-live="polite">
      {found.length > 0 && (
        <div className="notice warn">
          {found.map((c) => (
            <p key={c.line}>
              {c.line}行目は「<span className="mono">{c.opener}</span>」で始まるので、{c.previous}行目の続きとして読まれます。別の文なら、{c.previous}
              行目の文の終わりに「<span className="mono">;</span>」を付けてください。
            </p>
          ))}
        </div>
      )}
    </div>
  )
}
