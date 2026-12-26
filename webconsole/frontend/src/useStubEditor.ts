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
import * as api from './api'
import { EMPTY_DOC, replaced, typed } from './components/Editor'
import type { OpMessage, ScriptShape } from './components/OpStatus'
import { reveal } from './reveal'
import { sameJson } from './sameJson'
import { toShortMethod, withStubName } from './targets'
import type { ApiResult, Failure, ScriptForm, StubInfo } from './types'
import { useLatest } from './useLatest'
import { useStubs } from './useStubs'
import type { TargetState } from './useTarget'

/** 名前だけが替わったとき、打ち終わってから登録状況を確認するまでの待ち(ミリ秒)。 */
export const NAME_LOOKUP_DELAY_MS = 300

export type Registered =
  | { state: 'checking' }
  | { state: 'none' }
  | { state: 'found'; stub: StubInfo }
  | { state: 'error'; failure: Failure }

/** 名前のないスタブは「クラス#メソッド」、名前があれば「クラス#メソッド@名前」。 */
const keyOf = (className: string, method: string, name = '') => withStubName(`${className}#${method}`, name)

/** 画面に入力された名前。どの対象(クラス#メソッド)に付けたものかも持つ。 */
interface NameInput { base: string; name: string }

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
/** chosen は、shapes のうち選んでいる形。msg は、その形の文言。 */
interface KeyedMsg { key: string; msg: OpMessage; shapes?: ScriptShape[]; chosen?: ScriptForm }
const NO_MSG: OpMessage = { kind: 'none' }

/** 「スタブ」のタブとスタブ一覧の状態と操作。戻り値のスクリプト、選んでいる対象の登録状況、登録と解除を持つ。 */
export function useStubEditor(target: TargetState) {
  const { committed, method, ready } = target
  const base = committed !== '' && method !== '' ? keyOf(committed, method) : ''
  // 名前は、付けた対象と一緒に持つ。いまの対象と違えば空とみなすので、対象を替えたあとに前の名前が残らない。
  const [nameInput, setNameInput] = useState<NameInput>({ base: '', name: '' })
  const typedName = nameInput.base === base ? nameInput.name : ''
  // 前後の空白は送るときに取り除く。使えない文字の判定はサーバに任せる。
  const name = typedName.trim()
  // 確定済みのクラスとメソッドがそろった対象(と名前)。登録状況の確認の単位。
  const targetKey = base !== '' ? keyOf(committed, method, name) : null
  // 遅れて届いた応答を、いまの対象と比べるための参照。
  const now = useRef({ committed, method, name, key: targetKey })
  now.current = { committed, method, name, key: targetKey }
  // 別の対象になった名前は、戻ってきても出さない。
  if (nameInput.base !== base && nameInput.name !== '') setNameInput({ base, name: '' })
  const setName = (v: string) => setNameInput({ base, name: v })
  // 名前を、打つのではなく操作で決めた。登録状況を、待たずに確認する。
  const immediate = useRef(false)
  /** 対象に名前を付ける。返すのは、名前を含めた対象。 */
  const nameTarget = (className: string, m: string, nm: string) => {
    const key = keyOf(className, m, nm)
    if (key !== now.current.key) immediate.current = true
    setNameInput({ base: keyOf(className, m), name: nm })
    return key
  }

  const [doc, setDoc] = useState(EMPTY_DOC)
  const script = doc.text
  // 入力直後(再描画の前)に登録しても最新の内容を使えるよう、同期的に更新する参照も持つ。
  const text = useRef('')
  const type = (s: string) => { text.current = s; setDoc(typed(s)) }

  const [reg, setRegState] = useState<KeyedReg | null>(null)
  // 再描画の前に届いた応答とも比べられるよう、同期的に更新する参照も持つ。
  const regRef = useRef(reg)
  const setReg = (r: KeyedReg) => { regRef.current = r; setRegState(r) }
  /** いまの登録内容を、利用者が確かめたものとする。 */
  const acknowledge = (key: string) => {
    const r = regRef.current
    if (r?.key === key) setReg({ ...r, seen: scriptOf(r.status) })
  }
  const [message, setMessage] = useState<KeyedMsg>({ key: '', msg: NO_MSG })
  /** エディタを置き換える。前の内容についての案内は残さない。 */
  const replaceStub = (s: string) => {
    text.current = s
    setDoc(replaced(s))
    setMessage({ key: '', msg: NO_MSG })
  }
  const opEl = useRef<HTMLDivElement>(null)
  // 記録から作ったスクリプトを入れた回数。長いスクリプトでも、「登録」と説明が見える位置へ寄せる。
  const [inserted, setInserted] = useState(0)
  useEffect(() => {
    if (inserted > 0) reveal(opEl.current)
  }, [inserted])
  /** 形の名前、スクリプト、文言に替える。shapes は、その対象で選べる形すべて。 */
  const applyShape = (className: string, m: string, shapes: ScriptShape[], s: ScriptShape) => {
    const key = nameTarget(className, m, s.name)
    text.current = s.script
    setDoc(replaced(s.script))
    setMessage({ key, msg: s.message, shapes, chosen: s.id })
    setInserted((n) => n + 1)
  }
  /** 選んだ形に替える。 */
  const chooseShape = (id: ScriptForm) => {
    const s = shapes?.find((x) => x.id === id)
    if (s) applyShape(committed, method, shapes!, s)
  }
  // 別の対象になったら、形の選択は戻っても出さない(エディタは前の対象のスクリプトのままなので、取り違えやすい)。
  useEffect(() => {
    setMessage((p) => (p.shapes && p.key !== targetKey ? { ...p, shapes: undefined } : p))
  }, [targetKey])
  const [listMessage, setListMessage] = useState<OpMessage>(NO_MSG)

  const registered: Registered | null = reg && reg.key === targetKey ? reg.status : null
  const changedElsewhere = registered?.state === 'found' && reg?.seen !== undefined && reg.seen !== registered.stub.script
  const shown = message.key === targetKey ? message.msg : NO_MSG
  const shapes = message.key === targetKey ? message.shapes : undefined

  const lookupReq = useLatest()
  // 確認している対象。quiet は、一覧の中身が変わったときの取り直し(「確認中…」には戻さない)。
  const looking = useRef({ key: '', quiet: false })
  const busyRef = useRef(false)
  // 操作の最中で見送った取り直しがある。操作が終わってから行う。
  const recheckRef = useRef(false)
  const [busy, setBusy] = useState(false)

  // ---- スタブ一覧 ----
  const {
    stubs,
    loaded: stubsLoaded,
    failure: stubsFailure,
    reload: reloadList,
    dropAuto,
  } = useStubs(busyRef, recheck)
  /** 一覧の中身が変わったので、選択中の対象の登録状況も合わせる。 */
  function recheck() {
    recheckRef.current = busyRef.current
    if (busyRef.current) return
    const { committed: cn, method: m, name: nm } = now.current
    if (cn && m) void lookup(cn, m, nm, true)
  }

  // ---- 対象の登録状況 ----
  const lookup = useCallback(async (className: string, m: string, nm: string, quiet = false) => {
    const key = keyOf(className, m, nm)
    // 手動の確認の最中は、その応答に任せる(取り直しで「確認中…」のまま残さない)。
    if (quiet && lookupReq.running && !looking.current.quiet) return
    looking.current = { key, quiet }
    // 同じ対象の取り直しでは、確かめた内容を引き継ぐ。
    const seen = () => (regRef.current?.key === key ? regRef.current.seen : undefined)
    if (!quiet) setReg({ key, status: { state: 'checking' }, seen: seen() })
    const r = await lookupReq.run((signal) => api.fetchStub(className, m, nm, signal))
    if (!r) return
    let status: Registered
    if (r.ok) status = { state: 'found', stub: r.data }
    else if (r.failure.type === 'http' && r.failure.error.code === 'STUB_NOT_FOUND') status = { state: 'none' }
    else if (quiet) return // 取り直しの失敗では、前の状況を残す
    else status = { state: 'error', failure: r.failure }
    if (quiet) {
      const prev = regRef.current
      if (prev?.key === key && sameRegistered(prev.status, status)) return
      // 登録状況が替わったので、その対象についてタブに残る「登録しました。」などは、もう事実と違う。
      setMessage((p) => (p.key === key ? { key: '', msg: NO_MSG } : p))
    }
    const before = seen()
    setReg({ key, status, seen: before === undefined ? scriptOf(status) : before })
  }, [lookupReq])

  // 名前だけが替わる間(打っている途中)は、打ち終わってから確認する。対象が替わったときと、一覧から選んだときはすぐ確認する。
  const lastBase = useRef('')
  const lookupTimer = useRef<ReturnType<typeof setTimeout> | undefined>(undefined)
  const lookupPending = useRef(false)
  useEffect(() => {
    const onlyName = lastBase.current === base
    lastBase.current = base
    if (!committed || !method) return
    const atOnce = immediate.current || !onlyName
    immediate.current = false
    if (atOnce) {
      void lookup(committed, method, name)
      return
    }
    lookupPending.current = true
    lookupTimer.current = setTimeout(() => {
      lookupPending.current = false
      void lookup(committed, method, name)
    }, NAME_LOOKUP_DELAY_MS)
    return () => {
      clearTimeout(lookupTimer.current)
      lookupPending.current = false
    }
  }, [committed, method, base, name, lookup])

  // 登録・解除の応答が確認の応答より先に届いても、あとから古い確認の結果で上書きしない。
  const invalidateLookup = (key?: string) => {
    if (!key || looking.current.key === key) lookupReq.cancel()
  }
  /** 現在の対象についてのときだけ登録状況を反映する。 */
  const setRegFor = (key: string, status: Registered) => {
    if (now.current.key === key) setReg({ key, status, seen: scriptOf(status) })
  }
  /** 操作が失敗して状況が分からなくなったので、確認し直す。 */
  const relookup = (className: string, m: string, nm: string) => {
    const key = keyOf(className, m, nm)
    if (now.current.key !== key) return
    // 失敗と返っても、操作は届いているかもしれない。自分の変更を、ほかでの変更と取り違えない。
    setReg({ key, status: { state: 'checking' } })
    void lookup(className, m, nm)
  }

  // ---- 登録・解除 ----
  const tabMsg = (key: string) => (msg: OpMessage) => setMessage({ key, msg })

  /**
   * スタブを変える操作。同時に1つだけ。成功したら一覧を取り直し、失敗したら登録状況を確かめ直す。
   *
   * @param stub 変えるスタブ。全解除なら null
   * @param done 成功を、操作した対象についてだけ画面に反映し、示す文言を返す
   */
  async function changeStub<T>(
    setMsg: (m: OpMessage) => void,
    busyText: string,
    stub: { className: string; method: string; name: string } | null,
    send: () => Promise<ApiResult<T>>,
    done: (data: T) => string,
  ) {
    if (busyRef.current) return
    busyRef.current = true
    setBusy(true)
    // 操作より前に出した取得の応答で、操作の結果を上書きしない。
    dropAuto()
    if (lookupReq.running && looking.current.quiet) {
      lookupReq.cancel()
      recheckRef.current = true
    }
    // 待っている確認は、操作が終わってから行う(操作の前に出して、古い状況を返させない)。
    const deferLookup = lookupPending.current
    if (deferLookup) {
      clearTimeout(lookupTimer.current)
      lookupPending.current = false
    }
    invalidateLookup(stub ? keyOf(stub.className, stub.method, stub.name) : undefined)
    setMsg({ kind: 'busy', text: busyText })
    try {
      const r = await send()
      if (r.ok) {
        setMsg({ kind: 'ok', text: done(r.data) })
        void reloadList()
      } else {
        setMsg({ kind: 'failed', failure: r.failure })
        const changed = stub ?? { className: committed, method, name }
        relookup(changed.className, changed.method, changed.name)
      }
    } finally {
      busyRef.current = false
      setBusy(false)
      const t = now.current
      if (deferLookup && t.key && regRef.current?.key !== t.key) {
        // 操作で状況がわかった対象は、確認し直さない。
        recheckRef.current = false
        void lookup(t.committed, t.method, t.name)
      } else if (recheckRef.current) recheck()
    }
  }

  const register = () => {
    if (!ready) return
    const key = targetKey!
    return changeStub(tabMsg(key), '登録中…', { className: committed, method, name }, () => api.putStub(committed, method, name, text.current), (stub) => {
      setRegFor(key, { state: 'found', stub })
      return '登録しました。'
    })
  }

  const unregister = () => {
    if (!ready) return
    const key = targetKey!
    return changeStub(tabMsg(key), '解除中…', { className: committed, method, name }, () => api.deleteStub(committed, method, name), ({ removed }) => {
      setRegFor(key, { state: 'none' })
      return removed > 0 ? '解除しました。' : '登録されていませんでした。'
    })
  }

  const removeFromList = (s: StubInfo) => {
    const nm = s.name ?? ''
    const key = keyOf(s.className, s.method, nm)
    return changeStub(setListMessage, '解除中…', { className: s.className, method: s.method, name: nm }, () => api.deleteStub(s.className, s.method, nm), () => {
      setRegFor(key, { state: 'none' })
      // その対象についてタブに残る「登録しました。」などは、もう事実と違う。
      setMessage((p) => (p.key === key ? { key: '', msg: NO_MSG } : p))
      return `${withStubName(toShortMethod(s.method), nm)} を解除しました。`
    })
  }

  const clearAll = () =>
    changeStub(setListMessage, '全解除中…', null, api.deleteAllStubs, ({ removed }) => {
      if (now.current.key) setRegFor(now.current.key, { state: 'none' })
      setMessage({ key: '', msg: NO_MSG })
      return `${removed} 件のスタブを解除しました。`
    })

  // ---- 選択の反映 ----
  /** 一覧のスタブを、対象とエディタに反映する。 */
  function select(s: StubInfo) {
    // 一覧の値をそのまま使い、候補の取得を待たずに対象を確定させる。
    target.applyTarget({ className: s.className, method: s.method, beanName: '' })
    const key = nameTarget(s.className, s.method, s.name ?? '')
    replaceStub(s.script)
    setReg({ key, status: { state: 'found', stub: s }, seen: s.script })
  }

  /** 記録から選んだ対象を反映する。shapes があるときだけ、先頭の形で名前とエディタを置き換える。 */
  function prepare(className: string, m: string, shapes?: ScriptShape[]) {
    target.applyTarget({ className, method: m, beanName: '' })
    if (shapes) {
      // いまの登録内容を踏まえて作ったもので、置き換わることも文言で示す。
      acknowledge(keyOf(className, m, shapes[0]!.name))
      applyShape(className, m, shapes, shapes[0]!)
    } else {
      nameTarget(className, m, '')
    }
  }

  /** 登録内容をエディタへ読み込む。 */
  function loadRegistered(s: StubInfo) {
    acknowledge(keyOf(s.className, s.method, s.name ?? ''))
    replaceStub(s.script)
  }

  function reload() {
    setListMessage(NO_MSG)
    void reloadList()
    // 選択中の対象の登録状況も、一覧と同じ時点のものにする。
    if (committed && method) void lookup(committed, method, name)
  }

  const chosen = shapes?.find((s) => s.id === message.chosen)
  return {
    doc,
    /** いまの戻り値のスクリプト。 */
    script: () => text.current,
    type,
    /** 入力欄の名前(空白を含む)と、送る名前(前後の空白を除く)。 */
    nameInput: typedName,
    name,
    setName,
    registered,
    changedElsewhere,
    loadRegistered,
    message: shown,
    /** 形の選択。人が直した内容を消さないよう、選んでいる形の名前とスクリプトのままの間だけある。 */
    shapes: shown.kind !== 'none' && shapes && chosen?.script === script ? { all: shapes, chosen: chosen.id, choose: chooseShape } : null,
    opEl,
    busy,
    register,
    unregister,
    prepare,
    /** スタブ一覧。 */
    list: { stubs, loaded: stubsLoaded, failure: stubsFailure, message: listMessage, select, remove: removeFromList, clear: clearAll, reload },
  }
}

export type StubEditorState = ReturnType<typeof useStubEditor>
