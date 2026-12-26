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

import { buildScriptFile } from '../scriptFile'
import type { InvocationState } from '../useInvocation'
import type { TargetState } from '../useTarget'
import { Button } from './Button'
import { ContinuationNotice } from './ContinuationNotice'
import { Editor } from './Editor'
import { ResultView } from './ResultView'
import { SaveRow } from './SaveRow'

/** 「呼出し」のタブの中身。 */
export function InvokePanel({ target, invocation }: { target: TargetState; invocation: InvocationState }) {
  const { doc, type, run, running, result, resultEl } = invocation
  const { ready, dirty, classText, beanName } = target
  return (
    <>
      <div className="editor-label">引数のスクリプト</div>
      <Editor
        label="引数のスクリプト"
        doc={doc}
        onChange={type}
        onRun={run}
        placeholder="例: [1, 2]  (空なら引数なし。Ctrl/Cmd+Enter で実行)"
      />
      <div className="hint">最後の式の値が引数になります。配列は各要素、それ以外は1個、値なしは引数なしです。</div>
      <ContinuationNotice script={doc.text} />
      <div className="actions bar">
        <Button className="primary" onClick={() => void run()} disabled={!ready || running}>
          実行
        </Button>
        {running && <span className="muted">実行中…</span>}
        {!ready && (
          <span className="muted">
            {dirty && classText.trim() !== ''
              ? 'クラス名を最後まで入力すると操作できます。'
              : 'クラスとメソッドを選ぶと実行できます。'}
          </span>
        )}
      </div>
      <div ref={resultEl}>
        <ResultView result={result} />
      </div>
      <SaveRow target={target} body={() => buildScriptFile(invocation.script(), beanName)} />
    </>
  )
}
