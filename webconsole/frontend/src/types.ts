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
  /** 総称型の引数を実際の型で表した表記。表示のためのもので、消去した型と違うときだけある。 */
  actualMethod?: string
  /** 総称型を含む戻り値の実際の型。例 Optional<Customer>。表示のためのもので、消去した型と違うときだけある。 */
  actualReturnType?: string
}

export interface RecordingState {
  enabled: boolean
  /** 値を隠す、引数や項目の名前。空なら何も隠さない。古い対象アプリでは付かない。 */
  masked?: string[]
}

export interface StubInfo {
  className: string
  method: string
  script: string
  /** 登録してから動いた回数。古い対象アプリでは付かない。 */
  runs?: number
  /** runs のうち、結果を差し替えた回数。古い対象アプリでは付かない。 */
  replaced?: number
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

// ---- 呼出しの記録(docs/api.md §6) ----

export interface RecordSummary {
  id: number
  startedAt: string
  request: string
  status: number
  callCount: number
  /** どれかの呼出しでスタブが動いた。古い対象アプリでは付かない。 */
  stubbed?: boolean
  /** どれかの呼出しでスタブが結果を差し替えた。古い対象アプリでは付かない(そのときは stubbed で代える)。 */
  replaced?: boolean
  /** トランザクションを始めたメソッドが正常に戻ったが、そのトランザクションが取消しで、更新が残らない。true のときだけ付く。古い対象アプリでは付かない。 */
  rolledBack?: boolean
  /** リクエストを代表する呼出し。本文の違うリクエストを見分ける手がかり。古い対象アプリでは付かない。 */
  firstCall?: RecordFirstCall
  /** コントローラから直に呼んだ処理の、引数の値ごとの目印(場所:値)。changing は、毎回変わりそうな値のもの。古い対象アプリでは付かない。 */
  inputs?: { values: string[]; changing: string[] }
}

export interface RecordFirstCall {
  className: string
  method: string
  arguments: string[]
}

export interface RecordCall {
  index: number
  depth: number
  className: string
  method: string
  arguments?: string[]
  outcome: 'RETURNED' | 'THREW'
  result?: string
  exception?: { type: string; message?: string }
  transaction?: string
  /** 始まった時点では動いていなかったトランザクションが、中で始まった。true のときだけ付く。古い対象アプリでは付かない。 */
  transactionInside?: boolean
  stubbed?: boolean
  /** スタブが結果を差し替えたか。stubbed のときだけ付く。古い対象アプリでは付かない。 */
  replaced?: boolean
  /** 正常に戻ったが、そのトランザクションが取消しで、更新が残らない。true のときだけ付く。古い対象アプリでは付かない。 */
  rolledBack?: boolean
}

export interface RecordDetail extends RecordSummary {
  truncated?: boolean
  /** コンテナまで届いた例外。 */
  exception?: { type: string; message?: string }
  calls: RecordCall[]
}

/** 比較の結果の片側。calls の要素と同じ形だが、一部の項目は略されることがある。 */
export type DifferenceSide = Partial<RecordCall> & { index: number; className: string }

export type DifferenceKind = 'EXCEPTION' | 'PRESENCE' | 'TYPE' | 'VALUE' | 'CALL'

export interface Difference {
  kind: DifferenceKind | string
  base?: DifferenceSide
  target?: DifferenceSide
}

export interface RollbackPoint {
  className: string
  method: string
  /** スタブが動く時点では、まだトランザクションが始まっていない。true のときだけ付く。 */
  transactionInside?: boolean
}

export interface Comparison {
  base: number
  target: number
  differences: Difference[]
  suggested?: number
  outsideCalls?: boolean
  rollbackPoints: RollbackPoint[]
}

/** 記録とその中の呼出し(index)。 */
export interface CallRef {
  id: number
  call: number
}

/** 記録した呼出しと同じ結果になる、スタブのスクリプト。notes が空なら、同じ結果になることを確かめてある。 */
export interface RecordScript {
  className: string
  method: string
  script: string
  notes: string[]
  /** 記録と同じ引数のときだけ結果を返す形なら true。古い対象アプリの応答には付かない。 */
  conditional?: boolean
  /** conditional が true のときだけ付く、引数によらず返す形。 */
  unconditional?: { script: string; notes: string[] }
  /** 同じメソッドのスタブがいま登録されているか。登録すると置き換わる。古い対象アプリの応答には付かない。 */
  registered?: boolean
  /** 登録済みのスクリプトに、この引数の分を書き足した形。 */
  combined?: { script: string; notes: string[] }
}
