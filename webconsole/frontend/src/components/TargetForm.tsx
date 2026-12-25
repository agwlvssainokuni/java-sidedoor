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
import type { ChangeEvent, KeyboardEvent } from 'react'
import { classCandidates, methodLabel } from '../targets'
import type { TargetState } from '../useTarget'
import { Button } from './Button'
import { failureSummary } from './FailureView'

/** 対象(クラス・Bean・メソッド)の選択。 */
export function TargetForm({ target }: { target: TargetState }) {
  const {
    classText, setClassText, committed, allBeans, allBeansError, beans, methods,
    beanName, setBeanName, method, setMethod, loading, checking, notFound, dirty, commitClass, retry,
  } = target
  // 確定済みのクラスについてのエラーなので、打ち直している間は出さない。
  const classError = dirty ? null : target.classError

  const candidates = useMemo(() => classCandidates(allBeans), [allBeans])

  function onClassChange(e: ChangeEvent<HTMLInputElement>) {
    setClassText(e.target.value)
    // 候補の選択は inputType が insertReplacementText(または未設定)で届く。入力途中では確定しない。
    const type = (e.nativeEvent as InputEvent).inputType
    if (type === undefined || type === 'insertReplacementText') commitClass(e.target.value)
  }
  function onClassKeyDown(e: KeyboardEvent<HTMLInputElement>) {
    if (e.key === 'Enter' && !e.ctrlKey && !e.metaKey) {
      e.preventDefault()
      commitClass(classText)
    }
  }

  // 一覧から選んだ直後など、候補の取得前でも選択値が見えるようにする。
  const beanOptions = beans.some((b) => b.beanName === beanName) || !beanName ? beans : [{ beanName, className: committed }, ...beans]
  const hasMethod = methods.some((m) => m.method === method)

  return (
    <section className="target" aria-label="対象">
      <div className="field wide">
        <label htmlFor="class-input">クラス</label>
        <input
          id="class-input"
          className="mono"
          list="class-candidates"
          value={classText}
          onChange={onClassChange}
          onBlur={() => commitClass(classText)}
          onKeyDown={onClassKeyDown}
          placeholder="完全修飾名(Bean の一覧から補完できます)"
          autoComplete="off"
          spellCheck={false}
          aria-describedby="class-status"
          aria-invalid={classError?.type === 'http' && classError.error.code === 'CLASS_NOT_FOUND' ? true : undefined}
        />
        <datalist id="class-candidates">
          {candidates.map((b) => (
            <option key={b.className} value={b.className} label={b.beanName} />
          ))}
        </datalist>
        <div id="class-status" className="field-status" role="status">
          {classError && classError.type !== 'aborted' && (
            <>
              <span className="error-text">{failureSummary(classError)}</span>{' '}
              <Button className="small" onClick={retry}>
                再取得
              </Button>
            </>
          )}
          {!classError && (loading || checking) && <span className="muted">候補を取得中…</span>}
          {!classError && !loading && !checking && notFound && <span className="muted">このクラスは見つかりません。</span>}
          {!classError && !loading && !checking && !notFound && allBeansError && allBeansError.type !== 'aborted' && (
            <>
              <span className="muted">Bean の一覧を取得できませんでした({failureSummary(allBeansError)})。クラス名は直接入力できます。</span>{' '}
              <Button className="small" onClick={retry}>
                再取得
              </Button>
            </>
          )}
        </div>
      </div>

      <div className="field">
        <label htmlFor="bean-select">Bean</label>
        <select id="bean-select" value={beanName} onChange={(e) => setBeanName(e.target.value)}>
          <option value="">自動</option>
          {beanOptions.map((b) => (
            <option key={b.beanName} value={b.beanName}>
              {b.beanName}
            </option>
          ))}
        </select>
      </div>

      <div className="field">
        <label htmlFor="method-select">メソッド</label>
        <select id="method-select" className="mono" value={method} onChange={(e) => setMethod(e.target.value)}>
          <option value="">{committed ? (loading ? '取得中…' : '選択してください') : 'クラスを指定してください'}</option>
          {!hasMethod && method && <option value={method}>{method}</option>}
          {methods.map((m) => (
            <option key={m.method} value={m.method}>
              {methodLabel(m)}
            </option>
          ))}
        </select>
      </div>
    </section>
  )
}
