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

import { useState } from 'react'
import { fetchStubArchive } from '../api'
import { downloadBlob, stubArchiveFileName } from '../scriptFile'
import type { Failure, StubInfo } from '../types'
import { shortName, stubKey, toShortMethod, withStubName } from '../targets'
import { Button } from './Button'
import { ClassName, MethodName } from './ClassName'
import { FailureView } from './FailureView'

interface Props {
  stubs: StubInfo[]
  loaded: boolean
  failure: Failure | null
  busy: boolean
  /** 対象アプリが起動し直して失われたスタブ。 */
  lost: StubInfo[]
  selected?: { className: string; method: string; name: string }
  onSelect: (stub: StubInfo) => void
  onRemove: (stub: StubInfo) => void
  onClear: () => void
  onReload: () => void
  onRestore: () => void
  onDismiss: () => void
}

/** 動いた回数と、そのうち結果を差し替えた回数、失敗した回数の説明。 */
export function runsText({ runs, replaced, failed, skipped }: Pick<StubInfo, 'runs' | 'replaced' | 'failed' | 'skipped'>): string {
  if (runs === 0) return skipped > 0 ? 'まだ動いていません。先に動くスタブが結果を返しています' : 'まだ動いていません'
  if (failed === 0) {
    if (replaced === runs) return `${runs}回動き、結果を差し替えました`
    if (replaced === 0) return `${runs}回動きましたが、結果は差し替えていません`
    return `${runs}回動き、うち${replaced}回は結果を差し替えました`
  }
  if (failed === runs) return `${runs}回動き、失敗しました`
  if (replaced === 0) return `${runs}回動き、うち${failed}回は失敗しました`
  return `${runs}回動き、うち${replaced}回は結果を差し替え、${failed}回は失敗しました`
}

const listKey = (s: StubInfo) => withStubName(`${s.className}#${s.method}`, s.name)

export function StubList({ stubs, loaded, failure, busy, lost, selected, onSelect, onRemove, onClear, onReload, onRestore, onDismiss }: Props) {
  const [confirming, setConfirming] = useState(false)
  const [archiving, setArchiving] = useState(false)
  const [archiveFailure, setArchiveFailure] = useState<Failure | null>(null)

  async function saveAll() {
    setArchiving(true)
    setArchiveFailure(null)
    const r = await fetchStubArchive()
    setArchiving(false)
    if (r.ok) downloadBlob(stubArchiveFileName(new Date()), r.data)
    else setArchiveFailure(r.failure)
  }

  /** 同じメソッドのスタブ。一覧は動く順に並んでいる。 */
  const siblings = (s: StubInfo) => stubs.filter((x) => x.className === s.className && x.method === s.method)
  const numbered = stubs.some((s) => siblings(s).length > 1)

  return (
    <section className="card" aria-label="スタブ一覧">
      <div className="card-head">
        <h2>スタブ一覧</h2>
        <div className="actions">
          <Button onClick={onReload} disabled={busy}>
            再読込み
          </Button>
          <Button className="danger" onClick={() => setConfirming(true)} disabled={busy || stubs.length === 0}>
            全解除
          </Button>
        </div>
      </div>

      {lost.length > 0 && (
        <div className="notice warn" role="group" aria-label="失われたスタブ">
          <p>{`対象アプリが起動し直したので、${lost.length}件のスタブが失われました。`}</p>
          <details>
            <summary>失われたスタブの一覧</summary>
            <ul className="lost-list">
              {lost.map((s) => (
                <li key={listKey(s)} className="mono wrap">{listKey(s)}</li>
              ))}
            </ul>
          </details>
          <div className="actions">
            <Button className="primary" onClick={onRestore} disabled={busy}>
              {`${lost.length}件を登録し直す`}
            </Button>
            <Button onClick={onDismiss} disabled={busy}>閉じる</Button>
          </div>
        </div>
      )}

      {confirming && (
        <div className="confirm" role="group" aria-label="全解除の確認">
          <p>登録済みの {stubs.length} 件をすべて解除します。よろしいですか。</p>
          <div className="actions">
            <Button
              className="danger solid"
              disabled={busy}
              onClick={() => {
                setConfirming(false)
                onClear()
              }}
            >
              すべて解除する
            </Button>
            <Button onClick={() => setConfirming(false)}>やめる</Button>
          </div>
        </div>
      )}

      {failure && <FailureView failure={failure} />}
      {!failure && loaded && stubs.length === 0 && <p className="muted">登録済みのスタブはありません。</p>}
      {!failure && !loaded && <p className="muted">読込み中…</p>}

      {numbered && <p className="hint">番号は、同じメソッドのスタブが動く順です。</p>}
      <ul className="list">
        {stubs.map((s) => {
          const isSel = selected !== undefined && stubKey(selected.className, selected.method, selected.name) === stubKey(s.className, s.method, s.name)
          const same = siblings(s)
          return (
            <li key={listKey(s)} className={isSel ? 'selected' : undefined}>
              <button type="button" className="item" onClick={() => onSelect(s)} aria-current={isSel ? 'true' : undefined} title={listKey(s)}>
                <span className="mono item-main">
                  {same.length > 1 && <><span className="badge info">{same.indexOf(s) + 1}</span>{' '}</>}
                  <MethodName name={toShortMethod(s.method)} />
                  {s.name && `@${s.name}`}
                </span>
                <span className="mono item-sub"><ClassName name={s.className} /></span>
                <span className="item-sub">{runsText(s)}</span>
                {s.ineffective && <span className="item-sub item-failure">効かない見込み: {s.ineffective}</span>}
                {s.failed > 0 && s.failure && <span className="item-sub item-failure">最後の失敗: {s.failure}</span>}
              </button>
              <Button
                className="small"
                onClick={() => onRemove(s)}
                disabled={busy}
                aria-label={`解除: ${withStubName(shortName(s.className, s.method), s.name)}`}
              >
                解除
              </Button>
            </li>
          )
        })}
      </ul>

      {!failure && stubs.length > 0 && (
        <div className="save-row">
          <Button onClick={() => void saveAll()} disabled={archiving}>
            まとめて保存
          </Button>
          <span className="hint">
            登録済みのスタブを <span className="mono">&lt;クラス名&gt;/&lt;メソッド&gt;.js</span> の ZIP で保存します。名前があれば <span className="mono">&lt;メソッド&gt;@&lt;名前&gt;.js</span> になります。展開すると、CLI の{' '}
            <span className="mono">stub put</span> でまとめて登録できます。
          </span>
          {archiving && <span className="muted" role="status">ZIP を作っています…</span>}
          {archiveFailure && (
            <div className="script-failure" role="alert">
              <FailureView failure={archiveFailure} />
            </div>
          )}
        </div>
      )}
    </section>
  )
}
