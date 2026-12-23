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

/**
 * 対象(クラス・Bean・メソッド)の選択状態と、候補の取得。
 * クラスが確定したときに Bean とメソッドの候補を取得し、直前の取得は破棄する。
 */
export function useTarget() {
  const [classText, setClassText] = useState('')
  const [committed, setCommitted] = useState('')
  const [allBeans, setAllBeans] = useState<BeanInfo[]>([])
  const [allBeansError, setAllBeansError] = useState<Failure | null>(null)
  const [beans, setBeans] = useState<BeanInfo[]>([])
  const [methods, setMethods] = useState<MethodInfo[]>([])
  const [beanName, setBeanName] = useState('')
  const [method, setMethod] = useState('')
  const [classError, setClassError] = useState<Failure | null>(null)
  const [loading, setLoading] = useState(false)

  const controller = useRef<AbortController | null>(null)
  const loadedFor = useRef('')
  const failedRef = useRef(false)
  const committedRef = useRef('')
  const allCtl = useRef<AbortController | null>(null)
  const allState = useRef<'idle' | 'loading' | 'ok' | 'failed'>('idle')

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
    const [b, m] = await Promise.all([
      fetchBeans(className, c.signal),
      fetchMethods(className, c.signal),
    ])
    if (c.signal.aborted) return
    setLoading(false)
    setBeans(b.ok ? b.data : [])
    setMethods(m.ok ? m.data : [])
    const failure = !b.ok ? b.failure : !m.ok ? m.failure : null
    // 失敗したクラスは「取得済み」としない。同じクラスでも取り直せるようにする。
    failedRef.current = failure !== null
    if (!failure) loadedFor.current = className
    setClassError(failure && failure.type !== 'aborted' ? failure : null)
  }, [])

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
    [load, loadAllBeans],
  )

  /** スタブ一覧や履歴から対象をそのまま反映する。候補の取得を待たずに選択を確定させる。 */
  const applyTarget = useCallback(
    (t: Target) => {
      void loadAllBeans()
      setClassText(t.className)
      setBeanName(t.beanName)
      setMethod(t.method)
      if (t.className !== committedRef.current || loadedFor.current !== t.className) {
        committedRef.current = t.className
        setCommitted(t.className)
        void load(t.className)
      }
    },
    [load, loadAllBeans],
  )

  /** 「再取得」ボタン。 */
  const retry = useCallback(() => {
    void loadAllBeans()
    if (committedRef.current) void load(committedRef.current)
  }, [load, loadAllBeans])

  useEffect(() => () => controller.current?.abort(), [])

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
    /** 入力欄の内容が、確定済みのクラスと違う。 */
    dirty: classText.trim() !== committed,
    commitClass,
    applyTarget,
    retry,
  }
}

export type TargetState = ReturnType<typeof useTarget>
