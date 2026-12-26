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

import { useCallback, useEffect, useRef, useState } from 'react'
import type { KeyboardEvent } from 'react'
import * as api from './api'
import { ContinuationNotice } from './components/ContinuationNotice'
import { Editor, EMPTY_DOC, replaced, typed } from './components/Editor'
import { Button } from './components/Button'
import { FailureView } from './components/FailureView'
import { HistoryList } from './components/HistoryList'
import { RecordingPanel } from './components/RecordingPanel'
import { OpStatus } from './components/OpStatus'
import { ShapePicker } from './components/ShapePicker'
import type { OpMessage, ScriptShape, ScriptShapeId } from './components/OpStatus'
import { ResultView } from './components/ResultView'
import type { ResultState } from './components/ResultView'
import { StubList } from './components/StubList'
import { TabList } from './components/TabList'
import { TargetForm } from './components/TargetForm'
import { addHistory, clearHistory, HISTORY_KEY, loadHistory, markFailure } from './history'
import type { HistoryEntry } from './history'
import { reveal } from './reveal'
import { buildScriptFile, downloadText, scriptFileName } from './scriptFile'
import { toShortMethod } from './targets'
import type { Failure, StubInfo } from './types'
import { sameJson } from './sameJson'
import { useStubs } from './useStubs'
import { useTarget } from './useTarget'

type TabKey = 'invoke' | 'stub' | 'record'
const TABS: { key: TabKey; label: string }[] = [
  { key: 'invoke', label: '呼出し' },
  { key: 'stub', label: 'スタブ' },
  { key: 'record', label: '記録' },
]

type Registered =
  | { state: 'checking' }
  | { state: 'none' }
  | { state: 'found'; stub: StubInfo }
  | { state: 'error'; failure: Failure }

const keyOf = (className: string, method: string) => `${className}#${method}`

/** 登録されているスクリプト。未登録なら null、まだ分からなければ undefined。 */
const scriptOf = (r: Registered): string | null | undefined =>
  r.state === 'found' ? r.stub.script : r.state === 'none' ? null : undefined

/** 登録の内容が同じか。動いた回数は、呼ばれるたびに変わるので比べない。 */
const sameRegistered = (a: Registered, b: Registered) =>
  scriptOf(a) !== undefined ? scriptOf(a) === scriptOf(b) : sameJson(a, b)

// 登録状況と操作結果は、どの対象についてのものかを key で持つ。
// 表示は現在の対象と key が一致するものだけにして、別の対象に前の結果が出ないようにする。
/** seen は、利用者がこの画面で最後に確かめたか自分で変えた登録内容。いまの内容がこれと違えば、ほかで変えられている。 */
interface KeyedReg { key: string; status: Registered; seen?: string | null }
/** shown は、shapes を出してよい間のエディタの内容(選んでいる形のスクリプトのまま)。chosen は選んでいる形。 */
interface KeyedMsg { key: string; msg: OpMessage; shown?: string; shapes?: ScriptShape[]; chosen?: ScriptShapeId }
const NO_MSG: OpMessage = { kind: 'none' }

export function App() {
  const target = useTarget()
  const { committed, method, beanName, methods, dirty } = target
  // 確定済みのクラスとメソッドがそろった対象。登録状況の確認の単位。
  const targetKey = committed !== '' && method !== '' ? keyOf(committed, method) : null
  // 入力欄が確定済みのクラスと違う間は、操作を受け付けない(前のクラスのメソッドを実行しないため)。
  const ready = targetKey !== null && !dirty
  const targetKeyRef = useRef(targetKey)
  targetKeyRef.current = targetKey

  const [tab, setTab] = useState<TabKey>('invoke')
  const [argDoc, setArgDoc] = useState(EMPTY_DOC)
  const [stubDoc, setStubDoc] = useState(EMPTY_DOC)
  const stubScript = stubDoc.text
  // 入力直後(再描画の前)にキー操作が届いても最新の内容を使えるよう、同期的に更新する参照も持つ。
  const argText = useRef('')
  const stubText = useRef('')
  const typeArg = (text: string) => { argText.current = text; setArgDoc(typed(text)) }
  const typeStub = (text: string) => { stubText.current = text; setStubDoc(typed(text)) }
  const replaceArg = (text: string) => { argText.current = text; setArgDoc(replaced(text)) }
  const [result, setResult] = useState<ResultState>({ kind: 'idle' })
  const [history, setHistory] = useState<HistoryEntry[]>(loadHistory)

  const [reg, setRegState] = useState<KeyedReg | null>(null)
  // 再描画の前に届いた応答とも比べられるよう、同期的に更新する参照も持つ。
  const regRef = useRef(reg)
  const setReg = (r: KeyedReg) => { regRef.current = r; setRegState(r) }
  /** いまの登録内容を、利用者が確かめたものとする。 */
  const acknowledge = (key: string) => {
    const r = regRef.current
    if (r?.key === key) setReg({ ...r, seen: scriptOf(r.status) })
  }
  const [stubMsg, setStubMsg] = useState<KeyedMsg>({ key: '', msg: NO_MSG })
  /** エディタを置き換える。前の内容についての案内は残さない。 */
  const replaceStub = (text: string) => {
    stubText.current = text
    setStubDoc(replaced(text))
    setStubMsg({ key: '', msg: NO_MSG })
  }
  const stubOpEl = useRef<HTMLDivElement>(null)
  // 記録から作ったスクリプトを入れた回数。長いスクリプトでも、「登録」と説明が見える位置へ寄せる。
  const [inserted, setInserted] = useState(0)
  useEffect(() => {
    if (inserted > 0) reveal(stubOpEl.current)
  }, [inserted])
  /** 選んだ形のスクリプトと文言に替える。 */
  const chooseShape = (id: ScriptShapeId) => {
    const s = stubShapes?.find((x) => x.id === id)
    if (!s) return
    stubText.current = s.script
    setStubDoc(replaced(s.script))
    setStubMsg({ key: stubMsg.key, msg: s.message, shown: s.script, shapes: stubShapes, chosen: id })
    setInserted((n) => n + 1)
  }
  // 別の対象になったら、形の選択は戻っても出さない(エディタは前の対象のスクリプトのままなので、取り違えやすい)。
  useEffect(() => {
    setStubMsg((p) => (p.shapes && p.key !== targetKey ? { ...p, shapes: undefined } : p))
  }, [targetKey])
  const [listMsg, setListMsg] = useState<OpMessage>(NO_MSG)

  const registered: Registered | null = reg && reg.key === targetKey ? reg.status : null
  const changedElsewhere = registered?.state === 'found' && reg?.seen !== undefined && reg.seen !== registered.stub.script
  const shownStubMsg = stubMsg.key === targetKey ? stubMsg.msg : NO_MSG
  const stubShapes = stubMsg.key === targetKey ? stubMsg.shapes : undefined

  const resultEl = useRef<HTMLDivElement>(null)
  const running = result.kind === 'running'
  const runningRef = useRef(false)
  const invokeCtl = useRef<AbortController | null>(null)
  // quiet は、一覧の中身が変わったときの取り直し(「確認中…」には戻さない)。
  const lookupRef = useRef<{ key: string; ctl: AbortController; quiet: boolean } | null>(null)
  const stubBusyRef = useRef(false)
  // 操作の最中で見送った取り直しがある。操作が終わってから行う。
  const recheckRef = useRef(false)
  const [stubBusy, setStubBusy] = useState(false)
  const targetRef = useRef({ committed, method })
  targetRef.current = { committed, method }

  // ---- スタブ一覧 ----
  const {
    stubs,
    loaded: stubsLoaded,
    failure: stubsFailure,
    reload: reloadStubs,
    dropAuto,
  } = useStubs(stubBusyRef, recheck)
  /** 一覧の中身が変わったので、選択中の対象の登録状況も合わせる。 */
  function recheck() {
    recheckRef.current = stubBusyRef.current
    if (stubBusyRef.current) return
    const { committed: cn, method: m } = targetRef.current
    if (cn && m) void lookup(cn, m, true)
  }
  useEffect(() => () => invokeCtl.current?.abort(), [])

  // 別のタブでの履歴の変更を取り込む。
  useEffect(() => {
    const onStorage = (e: StorageEvent) => {
      if (e.key === HISTORY_KEY || e.key === null) setHistory(loadHistory())
    }
    window.addEventListener('storage', onStorage)
    return () => window.removeEventListener('storage', onStorage)
  }, [])

  // ---- 対象の登録状況 ----
  const lookup = useCallback(async (className: string, m: string, quiet = false) => {
    const key = keyOf(className, m)
    // 手動の確認の最中は、その応答に任せる(取り直しで「確認中…」のまま残さない)。
    const running = lookupRef.current
    if (quiet && running && !running.quiet && !running.ctl.signal.aborted) return
    lookupRef.current?.ctl.abort()
    const ctl = new AbortController()
    lookupRef.current = { key, ctl, quiet }
    // 同じ対象の取り直しでは、確かめた内容を引き継ぐ。
    const seen = () => (regRef.current?.key === key ? regRef.current.seen : undefined)
    if (!quiet) setReg({ key, status: { state: 'checking' }, seen: seen() })
    const r = await api.fetchStub(className, m, ctl.signal)
    if (ctl.signal.aborted) return // 古い応答は捨てる
    lookupRef.current = null
    let status: Registered
    if (r.ok) status = { state: 'found', stub: r.data }
    else if (r.failure.type === 'http' && r.failure.error.code === 'STUB_NOT_FOUND') status = { state: 'none' }
    else if (r.failure.type === 'aborted' || quiet) return // 取り直しの失敗では、前の状況を残す
    else status = { state: 'error', failure: r.failure }
    if (quiet) {
      const prev = regRef.current
      if (prev?.key === key && sameRegistered(prev.status, status)) return
      // 登録状況が替わったので、その対象についてタブに残る「登録しました。」などは、もう事実と違う。
      setStubMsg((p) => (p.key === key ? { key: '', msg: NO_MSG } : p))
    }
    const before = seen()
    setReg({ key, status, seen: before === undefined ? scriptOf(status) : before })
  }, [])

  useEffect(() => {
    if (!committed || !method) {
      lookupRef.current?.ctl.abort()
      lookupRef.current = null
      return
    }
    void lookup(committed, method)
    return () => lookupRef.current?.ctl.abort()
  }, [committed, method, lookup])

  // 登録・解除の応答が確認の応答より先に届いても、あとから古い確認の結果で上書きしない。
  const invalidateLookup = (key?: string) => {
    if (!key || lookupRef.current?.key === key) lookupRef.current?.ctl.abort()
  }
  /** 現在の対象についてのときだけ登録状況を反映する。 */
  const setRegFor = (key: string, status: Registered) => {
    if (targetKeyRef.current === key) setReg({ key, status, seen: scriptOf(status) })
  }
  /** 操作が失敗して状況が分からなくなったので、確認し直す。 */
  const relookup = (className: string, m: string) => {
    const key = keyOf(className, m)
    if (targetKeyRef.current !== key) return
    // 失敗と返っても、操作は届いているかもしれない。自分の変更を、ほかでの変更と取り違えない。
    setReg({ key, status: { state: 'checking' } })
    void lookup(className, m)
  }

  // ---- 呼出し ----
  const doInvoke = useCallback(async () => {
    if (!ready || runningRef.current) return
    runningRef.current = true
    const c = new AbortController()
    invokeCtl.current = c
    setResult({ kind: 'running' })
    const script = argText.current
    const entry: HistoryEntry = { className: committed, method, beanName, script, at: Date.now() }
    setHistory((h) => addHistory(h, entry))
    const r = await api.invoke(
      {
        className: committed,
        method,
        beanName: beanName || undefined,
        script: script.trim() ? script : undefined,
      },
      c.signal,
    )
    runningRef.current = false
    if (c.signal.aborted) return
    if (r.ok) {
      setResult({ kind: 'done', response: r.data })
      if (r.data.outcome === 'THREW') setHistory((h) => markFailure(h, entry, 'THREW'))
    } else if (r.failure.type === 'aborted') setResult({ kind: 'idle' })
    else {
      setResult({ kind: 'failed', failure: r.failure })
      setHistory((h) => markFailure(h, entry, 'ERROR'))
    }
  }, [ready, committed, method, beanName])

  // 結果が出たら、見える位置へ寄せる。結果が替わったときだけ動く。待つ間に別のタブへ移っていたら動かさない。
  useEffect(() => {
    if (tab === 'invoke' && (result.kind === 'done' || result.kind === 'failed')) reveal(resultEl.current)
  }, [result])

  function onKeyDown(e: KeyboardEvent<HTMLDivElement>) {
    // エディタ内の Ctrl/Cmd+Enter はエディタ側で処理済み。
    if (e.defaultPrevented) return
    if (e.key === 'Enter' && (e.ctrlKey || e.metaKey) && tab === 'invoke') {
      e.preventDefault()
      void doInvoke()
    }
  }

  // ---- スタブの登録・解除 ----
  // 同時に1つだけ。完了時の反映は、操作した対象(key)についてだけ行う。
  async function withStubBusy(setMsg: (m: OpMessage) => void, text: string, op: () => Promise<void>) {
    if (stubBusyRef.current) return
    stubBusyRef.current = true
    setStubBusy(true)
    // 操作より前に出した取得の応答で、操作の結果を上書きしない。
    dropAuto()
    if (lookupRef.current?.quiet) {
      lookupRef.current.ctl.abort()
      recheckRef.current = true
    }
    setMsg({ kind: 'busy', text })
    try {
      await op()
    } finally {
      stubBusyRef.current = false
      setStubBusy(false)
      if (recheckRef.current) recheck()
    }
  }
  const tabMsg = (key: string) => (msg: OpMessage) => setStubMsg({ key, msg })

  const doRegister = () => {
    if (!ready) return
    const [cn, m, script, key] = [committed, method, stubText.current, targetKey!]
    return withStubBusy(tabMsg(key), '登録中…', async () => {
      invalidateLookup(key)
      const r = await api.putStub(cn, m, script)
      if (r.ok) {
        setRegFor(key, { state: 'found', stub: r.data })
        tabMsg(key)({ kind: 'ok', text: '登録しました。' })
        void reloadStubs()
      } else {
        tabMsg(key)({ kind: 'failed', failure: r.failure })
        relookup(cn, m)
      }
    })
  }

  const doUnregister = () => {
    if (!ready) return
    const [cn, m, key] = [committed, method, targetKey!]
    return withStubBusy(tabMsg(key), '解除中…', async () => {
      invalidateLookup(key)
      const r = await api.deleteStub(cn, m)
      if (r.ok) {
        setRegFor(key, { state: 'none' })
        tabMsg(key)({ kind: 'ok', text: r.data.removed > 0 ? '解除しました。' : '登録されていませんでした。' })
        void reloadStubs()
      } else {
        tabMsg(key)({ kind: 'failed', failure: r.failure })
        relookup(cn, m)
      }
    })
  }

  const removeFromList = (s: StubInfo) => {
    const key = keyOf(s.className, s.method)
    return withStubBusy(setListMsg, '解除中…', async () => {
      invalidateLookup(key)
      const r = await api.deleteStub(s.className, s.method)
      if (r.ok) {
        setListMsg({ kind: 'ok', text: `${toShortMethod(s.method)} を解除しました。` })
        setRegFor(key, { state: 'none' })
        // その対象についてタブに残る「登録しました。」などは、もう事実と違う。
        setStubMsg((p) => (p.key === key ? { key: '', msg: NO_MSG } : p))
        void reloadStubs()
      } else {
        setListMsg({ kind: 'failed', failure: r.failure })
        relookup(s.className, s.method)
      }
    })
  }

  const clearAll = () =>
    withStubBusy(setListMsg, '全解除中…', async () => {
      invalidateLookup()
      const r = await api.deleteAllStubs()
      if (r.ok) {
        setListMsg({ kind: 'ok', text: `${r.data.removed} 件のスタブを解除しました。` })
        if (targetKeyRef.current) setRegFor(targetKeyRef.current, { state: 'none' })
        setStubMsg({ key: '', msg: NO_MSG })
        void reloadStubs()
      } else {
        setListMsg({ kind: 'failed', failure: r.failure })
        relookup(committed, method)
      }
    })

  // ---- 選択の反映 ----
  function selectStub(s: StubInfo) {
    // 一覧の値をそのまま使い、候補の取得を待たずに対象を確定させる。
    target.applyTarget({ className: s.className, method: s.method, beanName: '' })
    replaceStub(s.script)
    setReg({ key: keyOf(s.className, s.method), status: { state: 'found', stub: s }, seen: s.script })
    setTab('stub')
  }

  /** 記録のタブから、対象を選んでスタブのタブを開く。script があるときだけエディタを置き換える。 */
  function prepareStub(className: string, m: string, script?: string, message?: OpMessage, shapes?: ScriptShape[]) {
    target.applyTarget({ className, method: m, beanName: '' })
    if (script !== undefined) {
      // いまの登録内容を踏まえて作ったもので、置き換わることも message で示す。
      acknowledge(keyOf(className, m))
      replaceStub(script)
      setInserted((n) => n + 1)
    }
    if (message) setStubMsg({ key: keyOf(className, m), msg: message, shown: script, shapes, chosen: shapes?.[0]?.id })
    setTab('stub')
    // 押したボタンは隠れるので、キーボードの位置を見失わないようにする。
    document.getElementById('op-tab-stub')?.focus()
  }

  function selectHistory(h: HistoryEntry) {
    target.applyTarget({ className: h.className, method: h.method, beanName: h.beanName })
    replaceArg(h.script)
    setTab('invoke')
  }

  function reload() {
    setListMsg(NO_MSG)
    void reloadStubs()
    // 選択中の対象の登録状況も、一覧と同じ時点のものにする。
    if (committed && method) void lookup(committed, method)
  }

  // ---- 保存 ----
  // 同じ単純名の候補があるときは、サーバが shortMethod に正規の表記を入れる。案内と保存で同じ名前を使う。
  const fileName = scriptFileName(methods.find((m) => m.method === method)?.shortMethod ?? toShortMethod(method))

  function save() {
    if (!ready) return
    const body = tab === 'invoke' ? buildScriptFile(argText.current, beanName) : stubText.current
    downloadText(fileName, body)
  }

  const SavePane = (
    <div className="save-row">
      <Button onClick={save} disabled={!ready}>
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

  return (
    <div className="app" onKeyDown={onKeyDown}>
      <header className="app-header">
        <h1>sidedoor コンソール</h1>
        <p className="muted">対象アプリのメソッドを呼び出し、スタブを登録します。</p>
      </header>

      <div className="layout">
        <main className="main">
          <section className="card">
            <TabList tabs={TABS} selected={tab} onSelect={setTab} idPrefix="op" />

            {/* 入力の途中の内容や候補を保つため、「記録」のタブでは隠すだけでアンマウントしない。 */}
            <div className="target-wrap" hidden={tab === 'record'}>
              <TargetForm target={target} />
            </div>

            <div role="tabpanel" id="op-panel-invoke" aria-labelledby="op-tab-invoke" hidden={tab !== 'invoke'}>
              <div className="editor-label">引数のスクリプト</div>
              <Editor
                label="引数のスクリプト"
                doc={argDoc}
                onChange={typeArg}
                onRun={doInvoke}
                placeholder="例: [1, 2]  (空なら引数なし。Ctrl/Cmd+Enter で実行)"
              />
              <div className="hint">最後の式の値が引数になります。配列は各要素、それ以外は1個、値なしは引数なしです。</div>
              <ContinuationNotice script={argDoc.text} />
              <div className="actions bar">
                <Button className="primary" onClick={() => void doInvoke()} disabled={!ready || running}>
                  実行
                </Button>
                {running && <span className="muted">実行中…</span>}
                {!ready && (
                  <span className="muted">
                    {dirty && target.classText.trim() !== ''
                      ? 'クラス名を最後まで入力すると操作できます。'
                      : 'クラスとメソッドを選ぶと実行できます。'}
                  </span>
                )}
              </div>
              <div ref={resultEl}>
                <ResultView result={result} />
              </div>
              {SavePane}
            </div>

            <div role="tabpanel" id="op-panel-stub" aria-labelledby="op-tab-stub" hidden={tab !== 'stub'}>
              <RegisteredNote
                registered={registered}
                stubScript={stubScript}
                changedElsewhere={changedElsewhere}
                onLoad={(s) => {
                  acknowledge(keyOf(s.className, s.method))
                  replaceStub(s.script)
                }}
              />
              <div className="editor-label">戻り値のスクリプト</div>
              <Editor
                label="戻り値のスクリプト"
                doc={stubDoc}
                onChange={typeStub}
                placeholder="例: 9999"
              />
              <div className="hint">
                最後の式の値が戻り値になります。元の引数は <span className="mono">arg0</span>、
                <span className="mono">arg1</span>…、元の処理は <span className="mono">proceed()</span> で使えます。
              </div>
              <ContinuationNotice script={stubScript} />
              <div ref={stubOpEl}>
                <div className="actions bar">
                  <Button
                    className="primary"
                    onClick={() => void doRegister()}
                    disabled={!ready || stubBusy || stubScript.trim() === ''}
                  >
                    登録
                  </Button>
                  <Button onClick={() => void doUnregister()} disabled={!ready || stubBusy}>
                    解除
                  </Button>
                </div>
                <OpStatus message={shownStubMsg} />
                {/* 人が直した内容を消さないよう、選んでいる形のスクリプトのままの間だけ出す。 */}
                {shownStubMsg.kind !== 'none' && stubShapes && stubMsg.chosen && stubScript === stubMsg.shown && (
                  <ShapePicker shapes={stubShapes} chosen={stubMsg.chosen} onChoose={chooseShape} />
                )}
              </div>
              {SavePane}
            </div>

            <div role="tabpanel" id="op-panel-record" aria-labelledby="op-tab-record" hidden={tab !== 'record'}>
              <RecordingPanel active={tab === 'record'} onPrepareStub={prepareStub} />
            </div>
          </section>
        </main>

        <aside className="side">
          <StubList
            stubs={stubs}
            loaded={stubsLoaded}
            failure={stubsFailure}
            busy={stubBusy}
            selected={targetKey ? { className: committed, method } : undefined}
            onSelect={selectStub}
            onRemove={(s) => void removeFromList(s)}
            onClear={() => void clearAll()}
            onReload={reload}
          />
          <OpStatus message={listMsg} />
          <HistoryList entries={history} onSelect={selectHistory} onClear={() => setHistory(clearHistory())} />
        </aside>
      </div>
    </div>
  )
}

function RegisteredNote({
  registered,
  stubScript,
  changedElsewhere,
  onLoad,
}: {
  registered: Registered | null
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
    </div>
  )
}
