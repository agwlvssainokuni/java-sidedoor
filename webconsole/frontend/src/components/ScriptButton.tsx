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

import { isUnsupported } from '../recording'
import type { CallRef } from '../types'
import type { ScriptState } from '../useRecording'
import { Button } from './Button'
import { FailureView } from './FailureView'

/** 記録した呼出しからスクリプトを作る操作。画面の部品へ渡す。 */
export interface ScriptOps {
  state: ScriptState
  /** key は押したボタンを区別する。id は記録、call は呼出しの index。 */
  run: (key: string, id: number, call: number, target?: CallRef) => void
}

interface Props {
  ops: ScriptOps
  scriptKey: string
  id: number
  call: number
  /** 比べた相手の呼出し。引数の違いを条件から外すために送る。 */
  target?: CallRef
  label: string
  /** aria-label の <クラスの単純名>#<メソッド> の部分 */
  name: string
  primary?: boolean
}

/** 「同じ結果のスタブを用意」。読込み中は押せず、進行と失敗は、押したボタンの近くに示す。 */
export function ScriptButton({ ops, scriptKey, id, call, target, label, name, primary }: Props) {
  const { state } = ops
  const mine = state.kind !== 'idle' && state.key === scriptKey
  return (
    <>
      <Button
        className={primary ? 'small primary' : 'small'}
        onClick={() => ops.run(scriptKey, id, call, target)}
        disabled={state.kind === 'loading'}
        aria-label={`${label}: ${name}`}
      >
        {label}
      </Button>
      {mine && state.kind === 'loading' && <span className="muted" role="status">スクリプトを作っています…</span>}
      {mine && state.kind === 'failed' && (
        <div className="script-failure" role="alert">
          {isUnsupported(state.failure) ? (
            <div className="notice warn">
              <strong>この対象アプリは、記録からのスクリプトの作成に対応していません</strong>
              <p>対象アプリの core を新しくする必要があります。</p>
            </div>
          ) : (
            <FailureView failure={state.failure} />
          )}
        </div>
      )}
    </>
  )
}
