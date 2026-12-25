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

  const controller = useRef<AbortController | null>(null)
  const loadedFor = useRef('')
  const failedRef = useRef(false)
  const committedRef = useRef('')
  const checkCtl = useRef<AbortController | null>(null)
  const checkTimer = useRef<ReturnType<typeof setTimeout> | undefined>(undefined)
  const allCtl = useRef<AbortController | null>(null)
  const allState = useRef<'idle' | 'loading' | 'ok' | 'failed'>('idle')

  /** 取得結果を表示に反映する。load と確認で共通。 */
  const reflect = useCallback((className: string, r: ClassResult) => {
    setLoading(false)
    setBeans(r.beans)
    setMethods(r.methods)
    // 失敗したクラスは「取得済み」としない。同じクラスでも取り直せるようにする。
    failedRef.current = r.failure !== null
    loadedFor.current = r.failure ? '' : className
    setClassError(r.failure && r.failure.type !== 'aborted' ? r.failure : null)
  }, [])

  const load = useCallback(async (className: string) => {
    controller.current?.abort()
    loadedFor.current = ''
    failedRef.current = false
    setBeans([])
    setMethods([])
    setClassError(null)
    if (!className) {
      setLoading(false)
      return
    }
    const c = new AbortController()
    controller.current = c
    setLoading(true)
    const r = await fetchClass(className, c.signal)
    if (c.signal.aborted) return
    reflect(className, r)
  }, [reflect])

  /** 待ちのタイマーと確認中の要求を取り消す(応答が後から届いても何も変えない)。 */
  const cancelCheck = useCallback(() => {
    clearTimeout(checkTimer.current)
    checkCtl.current?.abort()
    checkCtl.current = null
    setChecking(false)
    setNotFound(false)
  }, [])

  const check = useCallback(
    async (cls: string) => {
      const c = new AbortController()
      checkCtl.current = c
      setChecking(true)
      const r = await fetchClass(cls, c.signal)
      if (c.signal.aborted) return
      checkCtl.current = null
      setChecking(false)
      if (r.failure?.type === 'aborted') return
      if (r.failure?.type === 'http' && r.failure.error.code === 'CLASS_NOT_FOUND') {
        setNotFound(true)
        return
      }
      // 取得済みの結果で確定する。古い load の応答に上書きさせない。
      controller.current?.abort()
      controller.current = null
      committedRef.current = cls
      setCommitted(cls)
      setBeanName('')
      setMethod('')
      reflect(cls, r)
    },
    [reflect],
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
    if (allState.current === 'loading' || allState.current === 'ok') return
    allState.current = 'loading'
    const c = new AbortController()
    allCtl.current = c
    const r = await fetchBeans(undefined, c.signal)
    if (c.signal.aborted) return
    if (r.ok) {
      allState.current = 'ok'
      setAllBeans(r.data)
      setAllBeansError(null)
    } else {
      allState.current = 'failed'
      if (r.failure.type !== 'aborted') setAllBeansError(r.failure)
    }
  }, [])

  useEffect(() => {
    void loadAllBeans()
    return () => {
      allCtl.current?.abort()
      allState.current = 'idle'
    }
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

  useEffect(
    () => () => {
      controller.current?.abort()
      clearTimeout(checkTimer.current)
      checkCtl.current?.abort()
    },
    [],
  )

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
    /** 入力欄の内容が、確定済みのクラスと違う。 */
    dirty: classText.trim() !== committed,
    commitClass,
    applyTarget,
    retry,
  }
}

export type TargetState = ReturnType<typeof useTarget>
