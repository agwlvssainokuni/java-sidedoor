// docs/api.md の応答の形。

export interface ExceptionInfo {
  type: string
  message?: string
  stackTrace?: string[]
  cause?: ExceptionInfo
}

export interface ApiError {
  code: string
  message: string
  candidates?: string[]
  exception?: ExceptionInfo
}

export interface BeanInfo {
  beanName: string
  className: string
}

export interface MethodInfo {
  /** 正規の表記。API へはこれを送る。 */
  method: string
  shortMethod: string
  returnType: string
  declaringClass: string
}

export interface StubInfo {
  className: string
  method: string
  script: string
}

export interface InvokeReturned {
  outcome: 'RETURNED'
  className: string
  method: string
  type?: string
  /** 精度が落ちるため表示には使わない。 */
  value?: unknown
  text: string
  serializationError?: ExceptionInfo
}

export interface InvokeThrew {
  outcome: 'THREW'
  className: string
  method: string
  exception: ExceptionInfo
}

export type InvokeResponse = InvokeReturned | InvokeThrew

/** 通信の失敗。サーバの応答の種類を区別して持つ。 */
export type Failure =
  | { type: 'http'; status: number; error: ApiError }
  | { type: 'unauthorized'; status: 401; error?: ApiError }
  | { type: 'not-json'; status: number; snippet: string }
  | { type: 'network'; message: string }
  | { type: 'aborted' }

export type ApiResult<T> = { ok: true; data: T } | { ok: false; failure: Failure }

export interface Target {
  className: string
  method: string
  beanName: string
}
