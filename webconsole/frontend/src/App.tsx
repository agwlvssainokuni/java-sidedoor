import { useCallback, useEffect, useRef, useState } from 'react'
import type { KeyboardEvent } from 'react'
import * as api from './api'
import { Editor, EMPTY_DOC, replaced, typed } from './components/Editor'
import { FailureView } from './components/FailureView'
import { HistoryList } from './components/HistoryList'
import { OpStatus } from './components/OpStatus'
import type { OpMessage } from './components/OpStatus'
import { ResultView } from './components/ResultView'
import type { ResultState } from './components/ResultView'
import { StubList } from './components/StubList'
import { TabList } from './components/TabList'
import { TargetForm } from './components/TargetForm'
import { addHistory, clearHistory, loadHistory } from './history'
import type { HistoryEntry } from './history'
import { buildScriptFile, downloadText, scriptFileName } from './scriptFile'
import { toShortMethod } from './targets'
import type { Failure, StubInfo } from './types'
import { useTarget } from './useTarget'

type TabKey = 'invoke' | 'stub'
const TABS: { key: TabKey; label: string }[] = [
  { key: 'invoke', label: '呼出し' },
  { key: 'stub', label: 'スタブ' },
]

type Registered =
  | { state: 'idle' }
  | { state: 'checking' }
  | { state: 'none' }
  | { state: 'found'; stub: StubInfo }
  | { state: 'error'; failure: Failure }

export function App() {
  const target = useTarget()
  const { committed, method, beanName, methods } = target
  const ready = committed !== '' && method !== ''

  const [tab, setTab] = useState<TabKey>('invoke')
  const [argDoc, setArgDoc] = useState(EMPTY_DOC)
  const [stubDoc, setStubDoc] = useState(EMPTY_DOC)
  const argScript = argDoc.text
  const stubScript = stubDoc.text
  const [result, setResult] = useState<ResultState>({ kind: 'idle' })
  const [history, setHistory] = useState<HistoryEntry[]>(loadHistory)

  const [stubs, setStubs] = useState<StubInfo[]>([])
  const [stubsLoaded, setStubsLoaded] = useState(false)
  const [stubsFailure, setStubsFailure] = useState<Failure | null>(null)
  const [registered, setRegistered] = useState<Registered>({ state: 'idle' })
  const [stubMsg, setStubMsg] = useState<OpMessage>({ kind: 'none' })
  const [listMsg, setListMsg] = useState<OpMessage>({ kind: 'none' })

  const running = result.kind === 'running'
  const runningRef = useRef(false)
  const invokeCtl = useRef<AbortController | null>(null)
  const stubsCtl = useRef<AbortController | null>(null)
  const stubBusyRef = useRef(false)
  const [stubBusy, setStubBusy] = useState(false)
  const stubScriptRef = useRef(stubScript)
  stubScriptRef.current = stubScript

  // ---- スタブ一覧 ----
  const reloadStubs = useCallback(async () => {
    stubsCtl.current?.abort()
    const c = new AbortController()
    stubsCtl.current = c
    const r = await api.fetchStubs(c.signal)
    if (c.signal.aborted) return
    if (r.ok) {
      setStubs(r.data)
      setStubsFailure(null)
      setStubsLoaded(true)
    } else if (r.failure.type !== 'aborted') {
      setStubsFailure(r.failure)
      setStubsLoaded(true)
    }
  }, [])

  useEffect(() => {
    void reloadStubs()
    return () => {
      stubsCtl.current?.abort()
      invokeCtl.current?.abort()
    }
  }, [reloadStubs])

  // ---- 対象の登録状況 ----
  useEffect(() => {
    if (!committed || !method) {
      setRegistered({ state: 'idle' })
      return
    }
    const c = new AbortController()
    setRegistered({ state: 'checking' })
    api.fetchStub(committed, method, c.signal).then((r) => {
      if (c.signal.aborted) return
      if (r.ok) {
        setRegistered({ state: 'found', stub: r.data })
        // 編集中のスクリプトがあるときは上書きしない(空のときだけ読み込む)。
        if (stubScriptRef.current.trim() === '') setStubDoc(replaced(r.data.script))
      } else if (r.failure.type === 'http' && r.failure.error.code === 'STUB_NOT_FOUND') {
        setRegistered({ state: 'none' })
      } else if (r.failure.type !== 'aborted') {
        setRegistered({ state: 'error', failure: r.failure })
      }
    })
    return () => c.abort()
  }, [committed, method])

  // 対象が変わったら、前の対象の操作結果は消す。
  useEffect(() => {
    setStubMsg({ kind: 'none' })
  }, [committed, method])

  // ---- 呼出し ----
  const doInvoke = useCallback(async () => {
    if (!ready || runningRef.current) return
    runningRef.current = true
    const c = new AbortController()
    invokeCtl.current = c
    setResult({ kind: 'running' })
    setHistory((h) => addHistory(h, { className: committed, method, beanName, script: argScript, at: Date.now() }))
    const r = await api.invoke(
      {
        className: committed,
        method,
        beanName: beanName || undefined,
        script: argScript.trim() ? argScript : undefined,
      },
      c.signal,
    )
    runningRef.current = false
    if (c.signal.aborted) return
    if (r.ok) setResult({ kind: 'done', response: r.data })
    else if (r.failure.type === 'aborted') setResult({ kind: 'idle' })
    else setResult({ kind: 'failed', failure: r.failure })
  }, [ready, committed, method, beanName, argScript])

  function onKeyDown(e: KeyboardEvent<HTMLDivElement>) {
    // エディタ内の Ctrl/Cmd+Enter はエディタ側で処理済み。
    if (e.defaultPrevented) return
    if (e.key === 'Enter' && (e.ctrlKey || e.metaKey) && tab === 'invoke') {
      e.preventDefault()
      void doInvoke()
    }
  }

  // ---- スタブの登録・解除 ----
  async function withStubBusy<T>(setMsg: (m: OpMessage) => void, text: string, op: () => Promise<T>) {
    if (stubBusyRef.current) return
    stubBusyRef.current = true
    setStubBusy(true)
    setMsg({ kind: 'busy', text })
    try {
      await op()
    } finally {
      stubBusyRef.current = false
      setStubBusy(false)
    }
  }

  const doRegister = () =>
    withStubBusy(setStubMsg, '登録中…', async () => {
      const r = await api.putStub(committed, method, stubScript)
      if (r.ok) {
        setRegistered({ state: 'found', stub: r.data })
        setStubMsg({ kind: 'ok', text: '登録しました。' })
        void reloadStubs()
      } else setStubMsg({ kind: 'failed', failure: r.failure })
    })

  const doUnregister = () =>
    withStubBusy(setStubMsg, '解除中…', async () => {
      const r = await api.deleteStub(committed, method)
      if (r.ok) {
        setRegistered({ state: 'none' })
        setStubMsg({ kind: 'ok', text: r.data.removed > 0 ? '解除しました。' : '登録されていませんでした。' })
        void reloadStubs()
      } else setStubMsg({ kind: 'failed', failure: r.failure })
    })

  const removeFromList = (s: StubInfo) =>
    withStubBusy(setListMsg, '解除中…', async () => {
      const r = await api.deleteStub(s.className, s.method)
      if (r.ok) {
        setListMsg({ kind: 'ok', text: `${toShortMethod(s.method)} を解除しました。` })
        if (s.className === committed && s.method === method) setRegistered({ state: 'none' })
        void reloadStubs()
      } else setListMsg({ kind: 'failed', failure: r.failure })
    })

  const clearAll = () =>
    withStubBusy(setListMsg, '全解除中…', async () => {
      const r = await api.deleteAllStubs()
      if (r.ok) {
        setListMsg({ kind: 'ok', text: `${r.data.removed} 件のスタブを解除しました。` })
        if (ready) setRegistered({ state: 'none' })
        void reloadStubs()
      } else setListMsg({ kind: 'failed', failure: r.failure })
    })

  // ---- 選択の反映 ----
  function selectStub(s: StubInfo) {
    // 一覧の値をそのまま使い、候補の取得を待たずに対象を確定させる。
    target.applyTarget({ className: s.className, method: s.method, beanName: '' })
    setStubDoc(replaced(s.script))
    setRegistered({ state: 'found', stub: s })
    setTab('stub')
  }

  function selectHistory(h: HistoryEntry) {
    target.applyTarget({ className: h.className, method: h.method, beanName: h.beanName })
    setArgDoc(replaced(h.script))
    setTab('invoke')
  }

  // ---- 保存 ----
  function save() {
    const short = methods.find((m) => m.method === method)?.shortMethod ?? toShortMethod(method)
    const body = tab === 'invoke' ? buildScriptFile(argScript, beanName) : stubScript
    downloadText(scriptFileName(short), body)
  }

  const SavePane = (
    <div className="save-row">
      <button type="button" onClick={save} disabled={!ready}>
        保存
      </button>
      <span className="hint">
        {ready ? (
          <>
            <span className="mono">{toShortMethod(method)}.js</span> として保存します。CLI で使うには、ディレクトリ名{' '}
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
          <TargetForm target={target} />

          <section className="card">
            <TabList tabs={TABS} selected={tab} onSelect={setTab} idPrefix="op" />

            <div role="tabpanel" id="op-panel-invoke" aria-labelledby="op-tab-invoke" hidden={tab !== 'invoke'}>
              <div className="editor-label">引数のスクリプト</div>
              <Editor
                label="引数のスクリプト"
                doc={argDoc}
                onChange={(text) => setArgDoc(typed(text))}
                onRun={doInvoke}
                placeholder="例: [1, 2]  (空なら引数なし。Ctrl/Cmd+Enter で実行)"
              />
              <div className="hint">最後の式の値が引数になります。配列は各要素、それ以外は1個、値なしは引数なしです。</div>
              <div className="actions bar">
                <button type="button" className="primary" onClick={() => void doInvoke()} disabled={!ready || running}>
                  実行
                </button>
                {running && <span className="muted">実行中…</span>}
                {!ready && <span className="muted">クラスとメソッドを選ぶと実行できます。</span>}
              </div>
              {SavePane}
              <ResultView result={result} />
            </div>

            <div role="tabpanel" id="op-panel-stub" aria-labelledby="op-tab-stub" hidden={tab !== 'stub'}>
              <RegisteredNote
                registered={registered}
                stubScript={stubScript}
                onLoad={(s) => setStubDoc(replaced(s.script))}
              />
              <div className="editor-label">戻り値のスクリプト</div>
              <Editor
                label="戻り値のスクリプト"
                doc={stubDoc}
                onChange={(text) => setStubDoc(typed(text))}
                placeholder="例: 9999  (最後の式の値が戻り値になります)"
              />
              <div className="actions bar">
                <button
                  type="button"
                  className="primary"
                  onClick={() => void doRegister()}
                  disabled={!ready || stubBusy || stubScript.trim() === ''}
                >
                  登録
                </button>
                <button type="button" onClick={() => void doUnregister()} disabled={!ready || stubBusy}>
                  解除
                </button>
              </div>
              <OpStatus message={stubMsg} />
              {SavePane}
            </div>
          </section>
        </main>

        <aside className="side">
          <StubList
            stubs={stubs}
            loaded={stubsLoaded}
            failure={stubsFailure}
            busy={stubBusy}
            selected={ready ? { className: committed, method } : undefined}
            onSelect={selectStub}
            onRemove={(s) => void removeFromList(s)}
            onClear={() => void clearAll()}
            onReload={() => {
              setListMsg({ kind: 'none' })
              void reloadStubs()
            }}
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
  onLoad,
}: {
  registered: Registered
  stubScript: string
  onLoad: (s: StubInfo) => void
}) {
  let body = null
  if (registered.state === 'checking') body = <span className="muted">登録状況を確認中…</span>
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
            <button type="button" className="small" onClick={() => onLoad(registered.stub)}>
              エディタへ読み込む
            </button>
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
