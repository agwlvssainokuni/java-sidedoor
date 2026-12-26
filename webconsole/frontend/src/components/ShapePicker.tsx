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

import { useId } from 'react'
import type { ScriptShape } from './OpStatus'
import type { ScriptForm } from '../types'

const LABELS: Record<ScriptForm, string> = {
  COMBINED: '登録済みのスクリプトに書き足す',
  CONDITIONAL: 'この引数のときだけ返す',
  UNCONDITIONAL: 'いつも返す',
}

/** 記録から作ったスクリプトの形を選ぶ。形が1つなら選ぶ余地がないので出さない。 */
export function ShapePicker({
  shapes,
  chosen,
  onChoose,
}: {
  shapes: ScriptShape[]
  chosen: ScriptForm
  onChoose: (id: ScriptForm) => void
}) {
  const name = useId()
  if (shapes.length < 2) return null
  return (
    <fieldset className="shapes">
      <legend>スクリプトの形</legend>
      {shapes.map((s) => (
        <label key={s.id} className="pick">
          <input type="radio" name={name} checked={s.id === chosen} onChange={() => onChoose(s.id)} />
          {LABELS[s.id]}
        </label>
      ))}
    </fieldset>
  )
}
