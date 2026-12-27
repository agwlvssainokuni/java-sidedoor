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
import { shortName, stubKey, toShortMethod, withStubName } from './targets'
import type { ApiResult, Failure, NewStub, ScriptForm, StubInfo } from './types'
import { keyOf, useStubs } from './useStubs'
import type { TargetState } from './useTarget'

export type Registered =
  | { state: 'checking' }
  | { state: 'none' }
  | { state: 'found'; stub: StubInfo }
  | { state: 'error'; failure: Failure }

/** 登録したスタブを一覧に反映する。並びは動く順なので、置き換えるときは位置を変えない。新しいものの位置は、取り直しで決まる。 */
const placed = (list: StubInfo[], s: StubInfo) =>
  list.some((x) => keyOf(x) === keyOf(s)) ? list.map((x) => (keyOf(x) === keyOf(s) ? s : x)) : [...list, s]

/**
 * 利用者が最後に確かめたか、自分で変えた登録内容(未登録なら null、分からなければ undefined)。
 * いまの内容がこれと違えば、ほかで変えられている。
 * recheck があれば、取り直した一覧が届いたときに、その内容を確かめたものとし直す。
 */
interface Seen { key: string; script?: string | null; recheck?: 'waiting' | 'arrived' }
const NOT_SEEN: Seen = { key: '' }

/**
 * 操作の結果か、用意したスクリプトの説明。どの対象についてのものかを key で持ち、別の対象には出さない。
 * at は、登録・解除を終えたときの登録内容。いまの内容がこれと違えば、「登録しました。」などは、もう事実と違う。
 * chosen は、shapes のうち選んでいる形。msg は、その形の文言。
 */
interface KeyedMsg { key: string; msg: OpMessage; at?: string | null; shapes?: ScriptShape[]; chosen?: ScriptForm }
const NO_MSG: OpMessage = { kind: 'none' }
const NOTHING: KeyedMsg = { key: '', msg: NO_MSG }

/**
 * 「スタブ」のタブとスタブ一覧の状態と操作。戻り値のスクリプト、登録と解除を持つ。
 * 選んでいる対象の登録状況は、別に持たずに、一覧から求める。2つを別に取ると、食い違わせない仕組みが要る。
 */
export function useStubEditor(target: TargetState) {
  const { committed, method, ready } = target

  // ---- スタブ一覧 ----
  const busyRef = useRef(false)
  const [busy, setBusy] = useState(false)
  const { stubs, setStubs, loaded, failure, coreVersion, lost, dropLost, clearLost, reload, dropAuto } = useStubs(busyRef)
  const findStub = (key: string) => stubs.find((s) => keyOf(s) === key)
  /** 登録されているスクリプト。未登録なら null。 */
  const scriptOf = (key: string) => findStub(key)?.script ?? null
  const [listMessage, setListMessage] = useState<OpMessage>(NO_MSG)

  // ---- 対象と名前 ----
  const base = committed !== '' && method !== '' ? stubKey(committed, method) : ''
  // 名前は、付けた対象と一緒に持つ。いまの対象と違えば空とみなすので、対象を替えたあとに前の名前が残らない。
  const [nameInput, setNameInput] = useState({ base: '', name: '' })
  // 別の対象になった名前は、戻ってきても出さない。
  if (nameInput.base !== base && nameInput.name !== '') setNameInput({ base, name: '' })
  const typedName = nameInput.base === base ? nameInput.name : ''
  // 前後の空白は送るときに取り除く。使えない文字の判定はサーバに任せる。
  const name = typedName.trim()
  const targetKey = base !== '' ? stubKey(committed, method, name) : ''

  // ---- 登録状況 ----
  const stub = findStub(targetKey)
  let registered: Registered | null
  if (targetKey === '') registered = null
  else if (stub) registered = { state: 'found', stub }
  else if (loaded) registered = { state: 'none' }
  else registered = failure ? { state: 'error', failure } : { state: 'checking' }

  const [seen, setSeen] = useState(NOT_SEEN)
  if (loaded && seen.key !== targetKey) setSeen({ key: targetKey, script: scriptOf(targetKey) })
  else if (seen.recheck === 'arrived') setSeen({ key: seen.key, script: scriptOf(seen.key) })
  const changedElsewhere = stub !== undefined && seen.key === targetKey && seen.script !== undefined && seen.script !== stub.script
  const arrived = useCallback(() => setSeen((s) => (s.recheck ? { ...s, recheck: 'arrived' } : s)), [])
  const refetch = useCallback(async () => {
    if (await reload()) arrived()
  }, [reload, arrived])
  // 取り直しに失敗したら、自動の取得が成功したときの内容で確かめる。
  useEffect(() => {
    if (failure === null) arrived()
  }, [failure, arrived])

  // ---- エディタ ----
  const [doc, setDoc] = useState(EMPTY_DOC)
  // 入力直後(再描画の前)に登録しても最新の内容を使えるよう、同期的に更新する参照も持つ。
  const text = useRef('')
  const type = (s: string) => { text.current = s; setDoc(typed(s)) }
  // 記録か一覧から入れたスクリプト。いまの内容がこれと同じなら、人は手を付けていない。
  const inserted = useRef('')
  const insert = (s: string) => {
    text.current = s
    inserted.current = s
    setDoc(replaced(s))
  }

  // 一覧は最大で5秒前のものなので、対象が決まったら取り直す。
  useEffect(() => {
    if (base === '') return
    // 選ぶ前に変わっていた分は、ほかでの変更として知らせない。エディタへ入れた内容から変わっていれば知らせる。
    setSeen((s) => (s.script === text.current ? s : { ...s, recheck: 'waiting' }))
    void refetch()
  }, [base, refetch])

  // ---- 文言 ----
  const [message, setMessage] = useState(NOTHING)
  if (message.at !== undefined && message.at !== scriptOf(message.key)) setMessage(NOTHING)
  // 別の対象になったら、形の選択は戻っても出さない(エディタは前の対象のスクリプトのままなので、取り違えやすい)。
  else if (message.shapes && message.key !== targetKey) setMessage({ ...message, shapes: undefined })
  const { msg, shapes, chosen: chosenId } = message.key === targetKey ? message : NOTHING

  /** 登録されている内容をエディタへ入れる。前の内容についての案内は残さない。 */
  const load = (key: string, s: string) => {
    insert(s)
    setSeen({ key, script: s })
    setMessage(NOTHING)
  }
  const opEl = useRef<HTMLDivElement>(null)
  // 記録から作ったスクリプトを入れた回数。長いスクリプトでも、「登録」と説明が見える位置へ寄せる。
  const [shaped, setShaped] = useState(0)
  useEffect(() => {
    if (shaped > 0) reveal(opEl.current)
  }, [shaped])
  /** 形の名前、スクリプト、文言に替える。all は、その対象で選べる形すべて。 */
  const applyShape = (className: string, m: string, all: ScriptShape[], s: ScriptShape) => {
    setNameInput({ base: stubKey(className, m), name: s.name })
    insert(s.script)
    setMessage({ key: stubKey(className, m, s.name), msg: s.message, shapes: all, chosen: s.id })
    setShaped((n) => n + 1)
  }

  // ---- 登録・解除 ----
  /**
   * スタブを変える操作。同時に1つだけ。成功したら一覧に反映し、どちらでも一覧を取り直す。
   *
   * @param isChanged 変えるスタブか
   * @param done 成功を反映した一覧と、示す文言。script は、変えたスタブが1つのときの、新しい登録内容(解除なら null)
   */
  async function changeStub<T>(
    setMsg: (m: OpMessage, at?: string | null) => void,
    busyText: string,
    isChanged: (key: string) => boolean,
    send: () => Promise<ApiResult<T>>,
    done: (data: T) => { apply: (p: StubInfo[]) => StubInfo[]; text: string; kind?: 'ok' | 'warn'; script?: string | null },
  ) {
    if (busyRef.current) return
    busyRef.current = true
    setBusy(true)
    dropAuto() // 操作より前に出した取得の応答で、操作の結果を上書きしない
    setMsg({ kind: 'busy', text: busyText })
    try {
      const r = await send()
      if (r.ok) {
        const { apply, text: okText, kind = 'ok', script } = done(r.data)
        setStubs(apply)
        setMessage((m) => (isChanged(m.key) ? NOTHING : m)) // 前の内容についての文言は、もう合わない
        setMsg({ kind, text: okText }, script)
      } else setMsg({ kind: 'failed', failure: r.failure })
      // 自分の変更を、ほかでの変更と取り違えない。失敗と返っても、操作は届いているかもしれない。
      setSeen((s) => (isChanged(s.key) ? { key: s.key, recheck: 'waiting' } : s))
      void refetch()
    } finally {
      busyRef.current = false
      setBusy(false)
    }
  }
  const only = (key: string) => (k: string) => k === key
  const without = (key: string) => (p: StubInfo[]) => p.filter((s) => keyOf(s) !== key)
  const tabMsg = (m: OpMessage, at?: string | null) => setMessage({ key: targetKey, msg: m, at })

  const register = () => {
    if (!ready) return
    return changeStub(tabMsg, '登録中…', only(targetKey), async () => {
      const r = await api.putStub(committed, method, name, text.current)
      if (r.ok) dropLost([keyOf(r.data)])
      return r
    }, (s) => ({
      apply: (p) => placed(p, s),
      text: s.ineffective ? `登録しましたが、効かない見込みです。${s.ineffective}` : '登録しました。',
      kind: s.ineffective ? 'warn' : 'ok',
      script: s.script,
    }))
  }

  /**
   * まとめて作ったスタブを、順に登録する。途中で失敗したら、そこで止める。文言は、呼んだ側に示す。
   *
   * @param okText 全部登録できたときの文言。件数を受け取る
   */
  const registerAll = (
    all: NewStub[],
    setMsg: (m: OpMessage) => void,
    okText: (n: number) => string = (n) => `${n}件のスタブを登録しました。同じリクエストをもう一度送ってください。`,
  ) => {
    const keys = new Set(all.map(keyOf))
    const added: StubInfo[] = []
    const failedText = () => {
      const s = all[added.length]!
      const before = added.length > 0 ? `${added.length}件を登録しました。` : ''
      return `${before}${added.length + 1}件目の ${withStubName(shortName(s.className, s.method), s.name)} を登録できませんでした。`
    }
    return changeStub(
      (m) => setMsg(m.kind === 'failed' ? { ...m, text: failedText() } : m),
      `${all.length}件のスタブを登録中…`,
      (key) => keys.has(key),
      async () => {
        for (const s of all) {
          const r = await api.putStub(s.className, s.method, s.name ?? '', s.script)
          if (!r.ok) return r
          added.push(r.data)
          dropLost([keyOf(r.data)]) // 途中で止まっても、登録できた分は失われたものに残さない
        }
        return { ok: true as const, data: added }
      },
      () => {
        const n = added.filter((s) => s.ineffective).length
        return {
          apply: (p) => added.reduce(placed, p),
          text: okText(added.length) + (n > 0 ? `うち${n}件は、効かない見込みです。スタブ一覧で理由を確かめてください。` : ''),
          kind: n > 0 ? 'warn' : 'ok',
        }
      },
    )
  }

  const unregister = () => {
    if (!ready) return
    return changeStub(tabMsg, '解除中…', only(targetKey), () => api.deleteStub(committed, method, name), ({ removed }) => ({
      apply: without(targetKey),
      text: removed > 0 ? '解除しました。' : '登録されていませんでした。',
      script: null,
    }))
  }

  const removeFromList = (s: StubInfo) =>
    changeStub(setListMessage, '解除中…', only(keyOf(s)), () => api.deleteStub(s.className, s.method, s.name ?? ''), () => ({
      apply: without(keyOf(s)),
      text: `${withStubName(toShortMethod(s.method), s.name)} を解除しました。`,
    }))

  const clearAll = () =>
    changeStub(setListMessage, '全解除中…', () => true, api.deleteAllStubs, ({ removed }) => {
      clearLost() // 解除したのは利用者なので、登録し直しを勧めない
      return { apply: () => [], text: `${removed} 件のスタブを解除しました。` }
    })

  // ---- 選択の反映 ----
  /** 一覧のスタブを、対象とエディタに反映する。 */
  function select(s: StubInfo) {
    // 一覧の値をそのまま使い、候補の取得を待たずに対象を確定させる。
    target.applyTarget({ className: s.className, method: s.method, beanName: '' })
    setNameInput({ base: stubKey(s.className, s.method), name: s.name ?? '' })
    load(keyOf(s), s.script)
  }

  /**
   * 記録から選んだ対象を反映する。shapes があれば、先頭の形で名前とエディタを置き換える。
   * なければ、対象だけを選ぶ。前の対象のために入れたスクリプトは、手を付けていなければ残さない(そのまま別のメソッドに登録してしまう)。
   */
  function prepare(className: string, m: string, all?: ScriptShape[]) {
    target.applyTarget({ className, method: m, beanName: '' })
    if (all) {
      applyShape(className, m, all, all[0]!)
      // いまの登録内容を踏まえて作ったもので、置き換わることも文言で示す。
      setSeen(NOT_SEEN)
      return
    }
    setNameInput({ base: stubKey(className, m), name: '' })
    if (text.current !== '' && text.current !== inserted.current) return
    const found = findStub(stubKey(className, m))
    if (found) load(keyOf(found), found.script)
    else {
      insert('')
      setMessage(NOTHING)
    }
  }

  const chosen = shapes?.find((s) => s.id === chosenId)
  return {
    doc,
    /** いまの戻り値のスクリプト。 */
    script: () => text.current,
    type,
    /** 入力欄の名前(空白を含む)と、送る名前(前後の空白を除く)。 */
    nameInput: typedName,
    name,
    setName: (v: string) => setNameInput({ base, name: v }),
    registered,
    /** 一覧を取得できていないので、registered は最後に取得できたときのもの。 */
    outdated: failure !== null && loaded,
    changedElsewhere,
    loadRegistered: (s: StubInfo) => load(keyOf(s), s.script),
    message: msg,
    /** 形の選択。人が直した内容を消さないよう、選んでいる形の名前とスクリプトのままの間だけある。 */
    shapes: shapes && chosen?.script === doc.text
      ? { all: shapes, chosen: chosen.id, choose: (id: ScriptForm) => applyShape(committed, method, shapes, shapes.find((s) => s.id === id)!) }
      : null,
    opEl,
    busy,
    register,
    registerAll,
    unregister,
    prepare,
    /** スタブ一覧。 */
    list: {
      stubs, loaded, failure, coreVersion, message: listMessage, select, remove: removeFromList, clear: clearAll,
      /** 再起動で失われたスタブ。 */
      lost,
      dismissLost: clearLost,
      restoreLost: () => registerAll(lost, setListMessage, (n) => `${n}件のスタブを登録し直しました。`),
      reload: () => {
        setListMessage(NO_MSG)
        void refetch()
      },
    },
  }
}

export type StubEditorState = ReturnType<typeof useStubEditor>
