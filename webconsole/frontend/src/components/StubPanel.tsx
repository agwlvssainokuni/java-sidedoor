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

import type { StubInfo } from '../types'
import type { Registered, StubEditorState } from '../useStubEditor'
import type { TargetState } from '../useTarget'
import { Button } from './Button'
import { ContinuationNotice } from './ContinuationNotice'
import { Editor } from './Editor'
import { FailureView } from './FailureView'
import { OpStatus } from './OpStatus'
import { SaveRow } from './SaveRow'
import { ShapePicker } from './ShapePicker'

/** 「スタブ」のタブの中身。 */
export function StubPanel({ target, stub }: { target: TargetState; stub: StubEditorState }) {
  const { doc, type, busy, shapes } = stub
  const { ready } = target
  return (
    <>
      <RegisteredNote
        registered={stub.registered}
        outdated={stub.outdated}
        stubScript={doc.text}
        changedElsewhere={stub.changedElsewhere}
        onLoad={stub.loadRegistered}
      />
      <div className="field stub-name">
        <label htmlFor="stub-name">スタブの名前(任意)</label>
        <input
          id="stub-name"
          className="mono"
          value={stub.nameInput}
          onChange={(e) => stub.setName(e.target.value)}
          autoComplete="off"
          spellCheck={false}
          aria-describedby="stub-name-hint"
        />
        <div className="hint" id="stub-name-hint">
          同じメソッドに複数のスタブを登録するときに付けます。名前の順に動き、<span className="mono">proceed()</span> で次へ進みます。名前のないものは最後です。
        </div>
      </div>
      <div className="editor-label">戻り値のスクリプト</div>
      <Editor label="戻り値のスクリプト" doc={doc} onChange={type} placeholder="例: 9999" />
      <div className="hint">
        最後の式の値が戻り値になります。元の引数は <span className="mono">arg0</span>、
        <span className="mono">arg1</span>…、次のスタブか元の処理は <span className="mono">proceed()</span> で動かせます。
        その結果の一部だけを変えるなら、<span className="mono">{'copy(proceed(), {price: 0})'}</span> のように書きます。
      </div>
      <ContinuationNotice script={doc.text} />
      <div ref={stub.opEl}>
        <div className="actions bar">
          <Button className="primary" onClick={() => void stub.register()} disabled={!ready || busy || doc.text.trim() === ''}>
            登録
          </Button>
          <Button onClick={() => void stub.unregister()} disabled={!ready || busy}>
            解除
          </Button>
        </div>
        <OpStatus message={stub.message} />
        {shapes && <ShapePicker shapes={shapes.all} chosen={shapes.chosen} onChoose={shapes.choose} />}
      </div>
      <SaveRow target={target} body={stub.script} name={stub.name} />
    </>
  )
}

function RegisteredNote({
  registered,
  outdated,
  stubScript,
  changedElsewhere,
  onLoad,
}: {
  registered: Registered | null
  outdated: boolean
  stubScript: string
  changedElsewhere: boolean
  onLoad: (s: StubInfo) => void
}) {
  let body = null
  if (!registered) body = null
  else if (registered.state === 'checking') body = <span className="muted">登録状況を確認中…</span>
  else if (registered.state === 'none') body = <span className="muted">この対象のスタブは登録されていません。</span>
  else if (registered.state === 'error') body = <FailureView failure={registered.failure} />
  else if (registered.state === 'found') {
    const same = registered.stub.script === stubScript
    body = (
      <>
        <span className="badge ok">登録済み</span>{' '}
        {same ? (
          <span className="muted">エディタの内容と同じです。</span>
        ) : (
          <>
            <span>エディタの内容と異なります。</span>{' '}
            <Button className="small" onClick={() => onLoad(registered.stub)}>
              エディタへ読み込む
            </Button>
            {changedElsewhere && stubScript.trim() !== '' && (
              <div className="notice warn">ほかで登録内容が変わりました。このまま登録すると上書きします。</div>
            )}
          </>
        )}
      </>
    )
  }
  return (
    <div className="registered" role="status">
      {body}
      {body && outdated && (
        <div className="error-text">スタブ一覧を取得できていないので、最後に取得できたときの内容です。</div>
      )}
    </div>
  )
}
