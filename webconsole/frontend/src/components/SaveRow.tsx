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

import { downloadText, scriptFileName } from '../scriptFile'
import { toShortMethod } from '../targets'
import type { TargetState } from '../useTarget'
import { Button } from './Button'

/** いまのスクリプトを、CLI で使える名前のファイルに保存する。body は、押したときの内容を返す。name は、スタブの名前。 */
export function SaveRow({ target, body, name = '' }: { target: TargetState; body: () => string; name?: string }) {
  const { committed, method, methods, ready } = target
  // 同じ単純名の候補があるときは、サーバが shortMethod に正規の表記を入れる。案内と保存で同じ名前を使う。
  const fileName = scriptFileName(methods.find((m) => m.method === method)?.shortMethod ?? toShortMethod(method), name)
  return (
    <div className="save-row">
      <Button onClick={() => downloadText(fileName, body())} disabled={!ready}>
        保存
      </Button>
      <span className="hint">
        {ready ? (
          <>
            <span className="mono">{fileName}</span> として保存します。CLI で使うには、ディレクトリ名{' '}
            <span className="mono">{committed}</span> の下に置いてください。
          </>
        ) : (
          '対象を選ぶと、規約どおりのファイル名で保存できます。'
        )}
      </span>
    </div>
  )
}
