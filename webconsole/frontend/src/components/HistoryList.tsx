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

import { scriptPreview } from '../history'
import type { HistoryEntry, HistoryFailure } from '../history'
import { Button } from './Button'
import { ClassName, MethodName } from './ClassName'
import { toShortMethod } from '../targets'

const FAILURES: Record<HistoryFailure, string> = { THREW: '例外', ERROR: 'エラー' }

interface Props {
  entries: HistoryEntry[]
  onSelect: (entry: HistoryEntry) => void
  onClear: () => void
}

export function HistoryList({ entries, onSelect, onClear }: Props) {
  return (
    <section className="card" aria-label="履歴">
      <div className="card-head">
        <h2>履歴</h2>
        <div className="actions">
          <Button onClick={onClear} disabled={entries.length === 0}>
            履歴を消去
          </Button>
        </div>
      </div>
      {entries.length === 0 && <p className="muted">呼出しの履歴はありません。</p>}
      <ul className="list">
        {entries.map((e, i) => (
          <li key={`${e.at}-${i}`}>
            <button type="button" className="item" onClick={() => onSelect(e)} title={e.script || '(引数なし)'}>
              <span className="item-head">
                <span className="mono item-main"><MethodName name={toShortMethod(e.method)} /></span>
                {e.failure && FAILURES[e.failure] && <span className="badge ng">{FAILURES[e.failure]}</span>}
              </span>
              <span className="mono item-arg">{scriptPreview(e.script)}</span>
              <span className="mono item-sub">
                <ClassName name={e.className} />
                {e.beanName && ` @${e.beanName}`}
              </span>
              <span className="item-sub">{new Date(e.at).toLocaleString('ja-JP')}</span>
            </button>
          </li>
        ))}
      </ul>
    </section>
  )
}
