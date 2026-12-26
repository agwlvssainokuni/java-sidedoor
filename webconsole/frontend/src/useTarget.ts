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
import { fetchBeans, fetchMethods } from './api'
import type { BeanInfo, Failure, MethodInfo, Target } from './types'
import { useLatest } from './useLatest'

/** クラス欄の入力が止まってから、クラスの有無を確かめるまでの待ち(ミリ秒)。 */
export const CLASS_CHECK_DELAY_MS = 400
/** Java の識別子を `.` でつないだ形。途中の入力(末尾が `.` など)は含めない。 */
const CLASS_NAME = /^[\p{L}\p{Nl}_$][\p{L}\p{Nl}\p{Nd}_$]*(\.[\p{L}\p{Nl}_$][\p{L}\p{Nl}\p{Nd}_$]*)*$/u

/** Bean とメソッドの候補を取得する。 */
async function fetchClass(className: string, signal: AbortSignal) {
  const [b, m] = await Promise.all([fetchBeans(className, signal), fetchMethods(className, signal)])
  const failure = !b.ok ? b.failure : !m.ok ? m.failure : null
  return { beans: b.ok ? b.data : [], methods: m.ok ? m.data : [], failure }
}
type ClassResult = Awaited<ReturnType<typeof fetchClass>>

/**
 * 対象(クラス・Bean・メソッド)の選択状態と、候補の取得。
 * クラスが確定したときに Bean とメソッドの候補を取得し、直前の取得は破棄する。
 * クラス欄の入力が止まったら、クラスがあるかを確かめ、あれば確定する。
 */
export function useTarget() {
  const [classText, setClassTextState] = useState('')
  const [committed, setCommitted] = useState('')
  const [allBeans, setAllBeans] = useState<BeanInfo[]>([])
  const [allBeansError, setAllBeansError] = useState<Failure | null>(null)
  const [beans, setBeans] = useState<BeanInfo[]>([])
  const [methods, setMethods] = useState<MethodInfo[]>([])
  const [beanName, setBeanName] = useState('')
  const [method, setMethod] = useState('')
  const [classError, setClassError] = useState<Failure | null>(null)
  const [loading, setLoading] = useState(false)
  const [checking, setChecking] = useState(false)
  const [notFound, setNotFound] = useState(false)

  const loadReq = useLatest()
  const loadedFor = useRef('')
  const failedRef = useRef(false)
  const committedRef = useRef('')
  const checkReq = useLatest()
  const checkTimer = useRef<ReturnType<typeof setTimeout> | undefined>(undefined)
  const allReq = useLatest()
  const allLoaded = useRef(false)

  /** 取得結果を表示に反映する。load と確認で共通。 */
  const reflect = useCallback((className: string, r: ClassResult) => {
    setLoading(false)
    setBeans(r.beans)
    setMethods(r.methods)
    // 失敗したクラスは「取得済み」としない。同じクラスでも取り直せるようにする。
    failedRef.current = r.failure !== null
    loadedFor.current = r.failure ? '' : className
    setClassError(r.failure)
  }, [])

  const load = useCallback(async (className: string) => {
    loadReq.cancel()
    loadedFor.current = ''
    failedRef.current = false
    setBeans([])
    setMethods([])
    setClassError(null)
    if (!className) {
      setLoading(false)
      return
    }
    setLoading(true)
    const r = await loadReq.run((signal) => fetchClass(className, signal))
    if (r) reflect(className, r)
  }, [loadReq, reflect])

  /** 待ちのタイマーと確認中の要求を取り消す(応答が後から届いても何も変えない)。 */
  const cancelCheck = useCallback(() => {
    clearTimeout(checkTimer.current)
    checkReq.cancel()
    setChecking(false)
    setNotFound(false)
  }, [checkReq])

  const check = useCallback(
    async (cls: string) => {
      setChecking(true)
      const r = await checkReq.run((signal) => fetchClass(cls, signal))
      if (!r) return
      setChecking(false)
      if (r.failure?.type === 'http' && r.failure.error.code === 'CLASS_NOT_FOUND') {
        setNotFound(true)
        return
      }
      // 取得済みの結果で確定する。古い load の応答に上書きさせない。
      loadReq.cancel()
      committedRef.current = cls
      setCommitted(cls)
      setBeanName('')
      setMethod('')
      reflect(cls, r)
    },
    [loadReq, checkReq, reflect],
  )

  const setClassText = useCallback(
    (text: string) => {
      setClassTextState(text)
      cancelCheck()
      const cls = text.trim()
      if (cls === committedRef.current || !CLASS_NAME.test(cls)) return
      checkTimer.current = setTimeout(() => void check(cls), CLASS_CHECK_DELAY_MS)
    },
    [cancelCheck, check],
  )

  /** Bean 全件(クラス欄の補完用)。失敗していれば、次の機会に取り直す。 */
  const loadAllBeans = useCallback(async () => {
    if (allReq.running || allLoaded.current) return
    const r = await allReq.run((signal) => fetchBeans(undefined, signal))
    if (!r) return
    if (r.ok) {
      allLoaded.current = true
      setAllBeans(r.data)
      setAllBeansError(null)
    } else setAllBeansError(r.failure)
  }, [allReq])

  useEffect(() => {
    void loadAllBeans()
  }, [loadAllBeans])

  const commitClass = useCallback(
    (text: string) => {
      const cls = text.trim()
      cancelCheck()
      void loadAllBeans()
      if (cls === committedRef.current) {
        // 確定済みと同じ入力でも、取得に失敗していれば取り直す。
        if (cls && failedRef.current) void load(cls)
        return
      }
      committedRef.current = cls
      setCommitted(cls)
      // クラスが変わったら、古い Bean・メソッドの選択を残さない。
      setBeanName('')
      setMethod('')
      void load(cls)
    },
    [load, loadAllBeans, cancelCheck],
  )

  /** スタブ一覧や履歴から対象をそのまま反映する。候補の取得を待たずに選択を確定させる。 */
  const applyTarget = useCallback(
    (t: Target) => {
      cancelCheck()
      void loadAllBeans()
      setClassTextState(t.className)
      setBeanName(t.beanName)
      setMethod(t.method)
      if (t.className !== committedRef.current || loadedFor.current !== t.className) {
        committedRef.current = t.className
        setCommitted(t.className)
        void load(t.className)
      }
    },
    [load, loadAllBeans, cancelCheck],
  )

  /** 「再取得」ボタン。 */
  const retry = useCallback(() => {
    cancelCheck()
    void loadAllBeans()
    if (committedRef.current) void load(committedRef.current)
  }, [load, loadAllBeans, cancelCheck])

  useEffect(() => () => clearTimeout(checkTimer.current), [])

  /** 入力欄の内容が、確定済みのクラスと違う。 */
  const dirty = classText.trim() !== committed

  return {
    classText,
    setClassText,
    committed,
    allBeans,
    allBeansError,
    beans,
    methods,
    beanName,
    setBeanName,
    method,
    setMethod,
    classError,
    loading,
    checking,
    notFound,
    dirty,
    /** 操作を受け付けるか。入力欄が確定済みのクラスと違う間は、前のクラスのメソッドを動かさないよう、受け付けない。 */
    ready: committed !== '' && method !== '' && !dirty,
    commitClass,
    applyTarget,
    retry,
  }
}

export type TargetState = ReturnType<typeof useTarget>
