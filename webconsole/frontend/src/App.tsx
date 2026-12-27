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
import type { KeyboardEvent } from 'react'
import { HistoryList } from './components/HistoryList'
import { InvokePanel } from './components/InvokePanel'
import { OpStatus } from './components/OpStatus'
import type { ScriptShape } from './components/OpStatus'
import { RecordingPanel } from './components/RecordingPanel'
import { StubList } from './components/StubList'
import { StubPanel } from './components/StubPanel'
import { TabList } from './components/TabList'
import { TargetForm } from './components/TargetForm'
import { useConsoleTarget } from './useConsoleTarget'
import { useInvocation } from './useInvocation'
import { useStubEditor } from './useStubEditor'
import { useTarget } from './useTarget'

type TabKey = 'invoke' | 'stub' | 'record'
const TABS: { key: TabKey; label: string }[] = [
  { key: 'invoke', label: '呼出し' },
  { key: 'stub', label: 'スタブ' },
  { key: 'record', label: '記録' },
]

/** 画面の全体。対象の選択、呼出し、スタブの状態はそれぞれの hook が持ち、ここではタブとその間のつなぎだけを行う。 */
export function App() {
  const [tab, setTab] = useState<TabKey>('invoke')
  const target = useTarget()
  const connection = useConsoleTarget()
  const invocation = useInvocation(target, tab === 'invoke')
  const stub = useStubEditor(target)
  const { committed, method } = target
  // どちらかの版が分からなければ、何も言わない。
  const mismatch = connection?.version != null && stub.list.coreVersion !== null && connection.version !== stub.list.coreVersion

  function onKeyDown(e: KeyboardEvent<HTMLDivElement>) {
    // エディタ内の Ctrl/Cmd+Enter はエディタ側で処理済み。
    if (e.defaultPrevented) return
    if (e.key === 'Enter' && (e.ctrlKey || e.metaKey) && tab === 'invoke') {
      e.preventDefault()
      void invocation.run()
    }
  }

  /** 記録のタブから、対象を選んでスタブのタブを開く。 */
  function prepareStub(className: string, m: string, shapes?: ScriptShape[]) {
    stub.prepare(className, m, shapes)
    setTab('stub')
    // 押したボタンは隠れるので、キーボードの位置を見失わないようにする。
    document.getElementById('op-tab-stub')?.focus()
  }

  return (
    <div className="app" onKeyDown={onKeyDown}>
      <header className="app-header">
        <h1>sidedoor コンソール</h1>
        <p className="muted">対象アプリのメソッドを呼び出し、スタブを登録します。</p>
        {connection && <p className="muted wrap">接続先: {connection.url}</p>}
        {connection?.version != null && <p className="muted">版: {connection.version}</p>}
      </header>
      {mismatch && (
        <p className="notice warn">
          対象アプリの core は {stub.list.coreVersion}、この Web コンソールは {connection.version} です。同じ版にそろえてください。
        </p>
      )}

      <div className="layout">
        <main className="main">
          <section className="card">
            <TabList tabs={TABS} selected={tab} onSelect={setTab} idPrefix="op" />

            {/* 入力の途中の内容や候補を保つため、「記録」のタブでは隠すだけでアンマウントしない。 */}
            <div className="target-wrap" hidden={tab === 'record'}>
              <TargetForm target={target} />
            </div>

            <div role="tabpanel" id="op-panel-invoke" aria-labelledby="op-tab-invoke" hidden={tab !== 'invoke'}>
              <InvokePanel target={target} invocation={invocation} />
            </div>

            <div role="tabpanel" id="op-panel-stub" aria-labelledby="op-tab-stub" hidden={tab !== 'stub'}>
              <StubPanel target={target} stub={stub} />
            </div>

            <div role="tabpanel" id="op-panel-record" aria-labelledby="op-tab-record" hidden={tab !== 'record'}>
              <RecordingPanel
                active={tab === 'record'}
                onPrepareStub={prepareStub}
                onRegisterStubs={(stubs, setMessage) => void stub.registerAll(stubs, setMessage)}
                stubBusy={stub.busy}
              />
            </div>
          </section>
        </main>

        <aside className="side">
          <StubList
            stubs={stub.list.stubs}
            loaded={stub.list.loaded}
            failure={stub.list.failure}
            busy={stub.busy}
            lost={stub.list.lost}
            selected={committed !== '' && method !== '' ? { className: committed, method, name: stub.name } : undefined}
            onSelect={(s) => {
              stub.list.select(s)
              setTab('stub')
            }}
            onRemove={(s) => void stub.list.remove(s)}
            onClear={() => void stub.list.clear()}
            onReload={stub.list.reload}
            onRestore={() => void stub.list.restoreLost()}
            onDismiss={stub.list.dismissLost}
          />
          <OpStatus message={stub.list.message} />
          <HistoryList
            entries={invocation.history}
            onSelect={(h) => {
              invocation.select(h)
              setTab('invoke')
            }}
            onClear={invocation.clearHistory}
          />
        </aside>
      </div>
    </div>
  )
}
