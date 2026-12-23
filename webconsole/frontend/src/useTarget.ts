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
  const committedRef = useRef('')

  const load = useCallback(async (className: string) => {
    controller.current?.abort()
    loadedFor.current = ''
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
    loadedFor.current = className
    setBeans(b.ok ? b.data : [])
    setMethods(m.ok ? m.data : [])
    const failure = !b.ok ? b.failure : !m.ok ? m.failure : null
    setClassError(failure && failure.type !== 'aborted' ? failure : null)
  }, [])

  useEffect(() => {
    const c = new AbortController()
    fetchBeans(undefined, c.signal).then((r) => {
      if (c.signal.aborted) return
      if (r.ok) setAllBeans(r.data)
      else if (r.failure.type !== 'aborted') setAllBeansError(r.failure)
    })
    return () => c.abort()
  }, [])

  const commitClass = useCallback(
    (text: string) => {
      const cls = text.trim()
      if (cls === committedRef.current) return
      committedRef.current = cls
      setCommitted(cls)
      // クラスが変わったら、古い Bean・メソッドの選択を残さない。
      setBeanName('')
      setMethod('')
      void load(cls)
    },
    [load],
  )

  /** スタブ一覧や履歴から対象をそのまま反映する。候補の取得を待たずに選択を確定させる。 */
  const applyTarget = useCallback(
    (t: Target) => {
      setClassText(t.className)
      setBeanName(t.beanName)
      setMethod(t.method)
      if (t.className !== committedRef.current || loadedFor.current !== t.className) {
        committedRef.current = t.className
        setCommitted(t.className)
        void load(t.className)
      }
    },
    [load],
  )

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
    commitClass,
    applyTarget,
  }
}

export type TargetState = ReturnType<typeof useTarget>
