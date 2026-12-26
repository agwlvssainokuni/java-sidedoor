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

import type {
  ApiError,
  ApiResult,
  BeanInfo,
  CallRef,
  Comparison,
  InvokeResponse,
  MethodInfo,
  RecordDetail,
  RecordingState,
  RecordScript,
  RecordSummary,
  StubInfo,
} from './types'

const BASE = '/sidedoor/v1'

function isApiError(v: unknown): v is ApiError {
  return (
    typeof v === 'object' &&
    v !== null &&
    typeof (v as ApiError).code === 'string' &&
    typeof (v as ApiError).message === 'string'
  )
}

/**
 * 応答を種類ごとの結果に分ける。例外は投げない。
 *
 * @param blobType 指定すると、この Content-Type の成功の応答を、読まずに Blob で返す(T は Blob)。
 *   成功でも Content-Type が違えば、JSON でない応答として失敗にする(ログイン画面の HTML など)。
 */
async function request<T>(
  path: string,
  init: { method?: string; body?: unknown; signal?: AbortSignal } = {},
  blobType?: string,
): Promise<ApiResult<T>> {
  let res: Response
  let text = ''
  try {
    res = await fetch(BASE + path, {
      method: init.method ?? 'GET',
      headers: {
        Accept: blobType ?? 'application/json',
        ...(init.body === undefined ? {} : { 'Content-Type': 'application/json' }),
      },
      body: init.body === undefined ? undefined : JSON.stringify(init.body),
      signal: init.signal,
    })
    if (blobType !== undefined && res.ok && isType(res, blobType)) {
      return { ok: true, data: (await res.blob()) as T }
    }
    text = await res.text()
  } catch (e) {
    if (init.signal?.aborted || (e instanceof DOMException && e.name === 'AbortError')) {
      return { ok: false, failure: { type: 'aborted' } }
    }
    return {
      ok: false,
      failure: { type: 'network', message: e instanceof Error ? e.message : String(e) },
    }
  }

  let json: unknown
  let parsed = false
  try {
    json = JSON.parse(text)
    parsed = true
  } catch {
    // JSON でない応答は下で扱う。
  }

  if (res.status === 401) {
    return {
      ok: false,
      failure: { type: 'unauthorized', status: 401, error: parsed && isApiError(json) ? json : undefined },
    }
  }
  if (!parsed || (blobType !== undefined && res.ok)) {
    return {
      ok: false,
      failure: { type: 'not-json', status: res.status, snippet: text.slice(0, 300) },
    }
  }
  if (!res.ok) {
    const error: ApiError = isApiError(json)
      ? json
      : { code: 'UNKNOWN', message: `想定外の応答です(HTTP ${res.status})` }
    return { ok: false, failure: { type: 'http', status: res.status, error } }
  }
  return { ok: true, data: json as T }
}

function isType(res: Response, type: string): boolean {
  return (res.headers.get('Content-Type') ?? '').toLowerCase().split(';')[0]!.trim() === type
}

function query(params: Record<string, string | undefined>): string {
  const q = new URLSearchParams()
  for (const [k, v] of Object.entries(params)) {
    if (v !== undefined) q.set(k, v)
  }
  const s = q.toString()
  return s ? `?${s}` : ''
}

export async function fetchBeans(className?: string, signal?: AbortSignal) {
  const r = await request<{ beans: BeanInfo[] }>('/beans' + query({ className }), { signal })
  return r.ok ? { ok: true as const, data: r.data.beans ?? [] } : r
}

export async function fetchMethods(className: string, signal?: AbortSignal) {
  const r = await request<{ methods: MethodInfo[] }>('/methods' + query({ className }), { signal })
  return r.ok ? { ok: true as const, data: r.data.methods ?? [] } : r
}

export function invoke(
  body: { className: string; method: string; beanName?: string; script?: string },
  signal?: AbortSignal,
) {
  return request<InvokeResponse>('/invocations', { method: 'POST', body, signal })
}

export async function fetchStubs(signal?: AbortSignal) {
  const r = await request<{ stubs: StubInfo[] }>('/stubs', { signal })
  return r.ok ? { ok: true as const, data: r.data.stubs ?? [] } : r
}

/** 登録済みのスタブをまとめた ZIP。 */
export function fetchStubArchive(signal?: AbortSignal) {
  return request<Blob>('/stub-archive', { signal }, 'application/zip')
}

export function fetchStub(className: string, method: string, signal?: AbortSignal) {
  return request<StubInfo>('/stub' + query({ className, method }), { signal })
}

export function putStub(className: string, method: string, script: string, signal?: AbortSignal) {
  return request<StubInfo>('/stub' + query({ className, method }), {
    method: 'PUT',
    body: { script },
    signal,
  })
}

export function deleteStub(className: string, method: string, signal?: AbortSignal) {
  return request<{ removed: number }>('/stub' + query({ className, method }), {
    method: 'DELETE',
    signal,
  })
}

export function deleteAllStubs(signal?: AbortSignal) {
  return request<{ removed: number }>('/stubs', { method: 'DELETE', signal })
}

// ---- 呼出しの記録 ----

export function fetchRecording(signal?: AbortSignal) {
  return request<RecordingState>('/recording', { signal })
}

export function putRecording(enabled: boolean, signal?: AbortSignal) {
  return request<RecordingState>('/recording', { method: 'PUT', body: { enabled }, signal })
}

export async function fetchRecords(signal?: AbortSignal) {
  const r = await request<{ records: RecordSummary[] }>('/records', { signal })
  return r.ok ? { ok: true as const, data: r.data.records ?? [] } : r
}

export function deleteRecords(signal?: AbortSignal) {
  return request<{ removed: number }>('/records', { method: 'DELETE', signal })
}

export function fetchRecord(id: number, signal?: AbortSignal) {
  return request<RecordDetail>('/record' + query({ id: String(id) }), { signal })
}

export function fetchComparison(base: number, target: number, signal?: AbortSignal) {
  return request<Comparison>('/comparison' + query({ base: String(base), target: String(target) }), { signal })
}

/** target は、比べた相手の記録とその中の呼出し。2つの呼出しで値の違う引数を、条件から外すために送る。 */
export function fetchRecordScript(id: number, call: number, signal?: AbortSignal, target?: CallRef) {
  const params: Record<string, string> = { id: String(id), call: String(call) }
  if (target) {
    params.target = String(target.id)
    params.targetCall = String(target.call)
  }
  return request<RecordScript>('/record-script' + query(params), { signal })
}
