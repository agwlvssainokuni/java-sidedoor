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
  /** 総称型の引数を実際の型で表した表記。表示のためのもので、消去した型と違うときだけある。 */
  actualMethod?: string
  /** 総称型を含む戻り値の実際の型。例 Optional<Customer>。表示のためのもので、消去した型と違うときだけある。 */
  actualReturnType?: string
}

export interface RecordingState {
  enabled: boolean
  /** 値を隠す、引数や項目の名前。空なら何も隠さない。 */
  masked: string[]
}

export interface StubInfo {
  className: string
  method: string
  /** 同じメソッドのスタブを区別する名前。なければ省かれる。 */
  name?: string
  script: string
  /** 登録してから動いた回数。 */
  runs: number
  /** runs のうち、結果を差し替えた回数。 */
  replaced: number
  /** スクリプトが失敗した回数(runs のうち。replaced には含まない)。 */
  failed: number
  /** 最後に失敗した理由。失敗していなければない。改行を含むことがある。 */
  failure?: string
  /** 先に動く別のスタブが結果を返したので、動かなかった回数。 */
  skipped: number
  /** 効かない見込みの理由。見込みがなければ省かれる。1度でも動くとなくなる。 */
  ineffective?: string
}

/** `GET /stubs` の応答。 */
export interface StubList {
  /** 対象アプリが起動した時刻。起動し直すまで変わらない。 */
  startedAt: string
  /** 組み込んだ core の版。分からなければ省かれる。 */
  version?: string
  stubs: StubInfo[]
}

/** 登録するスタブ。 */
export type NewStub = Pick<StubInfo, 'className' | 'method' | 'name' | 'script'>

export interface InvokeReturned {
  outcome: 'RETURNED'
  className: string
  method: string
  type?: string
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
  /** どれかの呼出しでスタブが動いた。true のときだけ付く。 */
  stubbed?: boolean
  /** どれかの呼出しでスタブが結果を差し替えた。stubbed のときだけ付く。 */
  replaced?: boolean
  /** トランザクションを始めたメソッドが正常に戻ったが、そのトランザクションが取消しで、更新が残らない。true のときだけ付く。 */
  rolledBack?: boolean
  /** リクエストを代表する呼出し。本文の違うリクエストを見分ける手がかり。呼出しが1件もなければ付かない。 */
  firstCall?: RecordFirstCall
}

/** 一覧の記録。次の2つは、一覧のときだけ付く(記録1件の内容には付かない)。 */
export interface ListedRecord extends RecordSummary {
  /** この記録を比較先にするときに、サーバが勧める基準の id。なければ省略。 */
  suggestedBase?: number
  /** この記録を基準にするときに、サーバが勧める比較先の id。なければ省略。 */
  suggestedTarget?: number
}

/** サーバが勧める、比べる2件の id。 */
export interface SuggestedPair {
  base: number
  target: number
}

export interface RecordList {
  records: ListedRecord[]
  /** 比べるのに勧める2件。なければ省略。 */
  suggested?: SuggestedPair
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
  arguments: string[]
  outcome: 'RETURNED' | 'THREW'
  result?: string
  exception?: { type: string; message?: string }
  transaction?: string
  /** 始まった時点では動いていなかったトランザクションが、中で始まった。true のときだけ付く。 */
  transactionInside?: boolean
  stubbed?: boolean
  /** スタブが結果を差し替えたか。stubbed のときだけ付く。 */
  replaced?: boolean
  /** 正常に戻ったが、そのトランザクションが取消しで、更新が残らない。true のときだけ付く。 */
  rolledBack?: boolean
}

export interface RecordDetail extends RecordSummary {
  truncated?: boolean
  /** コンテナまで届いた例外。 */
  exception?: { type: string; message?: string }
  calls: RecordCall[]
}

/** 戻り値の中で値が違う場所。 */
export interface DifferencePlace {
  /** 戻り値の中の場所。戻り値そのものなら空文字列。 */
  path: string
  /** その場所の値を表示用にした文字列。ない側は省略。 */
  base?: string
  target?: string
}

/** 同じメソッドの呼出しの、結果の違い。両側は calls の要素と同じ形。 */
export interface ResultDifference {
  kind: 'EXCEPTION' | 'PRESENCE' | 'TYPE' | 'VALUE'
  base: RecordCall
  target: RecordCall
  /** 違う場所。最大10件。1つもなければ省略。 */
  places?: DifferencePlace[]
  /** places に収まらなかった数。なければ省略。 */
  morePlaces?: number
}

/** 続けて行った、片方だけの呼出し。base と target は、それぞれの最初のもので、少なくともどちらかがある。 */
export interface CallDifference {
  kind: 'CALL'
  base?: RecordCall
  target?: RecordCall
  /** 呼出しの数。なければ省略。 */
  baseOnly?: number
  targetOnly?: number
}

export type Difference = ResultDifference | CallDifference

export type DifferenceKind = Difference['kind']

export interface RollbackPoint {
  className: string
  method: string
  /** そこに登録する、更新だけを取り消すスクリプト。 */
  script: string
  /** 登録する前に知らせること。 */
  warnings: string[]
}

export interface Comparison {
  base: number
  target: number
  differences: Difference[]
  suggested?: number
  /** 引数の値の違うリクエストどうしの比較。違うときだけ付く。 */
  argumentsDiffer?: boolean
  outsideCalls?: boolean
  /** 違いは見つからなかったが、中身を比べられない部分のある呼出し。なければ省かれる。 */
  uncompared?: UncomparedCall[]
  /** どちらかの記録が、呼出しが多すぎて途中で終わっている。 */
  truncated?: boolean
  rollbackPoints: RollbackPoint[]
}

/** 結果の中身を比べられなかった呼出し。reason は、比べられない部分の場所と理由。 */
export interface UncomparedCall {
  index: number
  className: string
  method: string
  reason: string
}

/** 記録とその中の呼出し(index)。 */
export interface CallRef {
  id: number
  call: number
}

/** 記録から作るスクリプトの形。 */
export type ScriptForm = 'CONDITIONAL' | 'UNCONDITIONAL'

/** 選べるスクリプトの形のひとつ。notes が空なら、記録と同じ結果になることを確かめてある。 */
export interface ProposedForm {
  form: ScriptForm
  /** 勧めるスタブの名前。名前なしを勧めるときは省かれる。 */
  name?: string
  script: string
  /** 記録と同じにならない点。スクリプトの先頭のコメントにもある。 */
  notes: string[]
  /** この形を登録するときの注意。文の終わりに「。」は付かない。 */
  warnings: string[]
}

/** 記録した呼出しと同じ結果になる、スタブのスクリプトの候補。forms は勧める順で、先頭が勧める形。 */
export interface RecordScript {
  className: string
  method: string
  forms: ProposedForm[]
}

/** 成功した記録と同じ結果にする、スタブの組。 */
export interface ReplayPlan {
  /** メソッドごとに1つ。呼び出した順。 */
  stubs: ReplayStub[]
  /** スクリプトを作れなかった呼出し。 */
  unavailable: UnavailableCall[]
}

export interface ReplayStub extends ProposedForm {
  /** 元にした呼出しの index。 */
  call: number
  className: string
  method: string
  /** 失敗した記録との違い。CALL なら、失敗した記録では行われなかった。違いがないか、比べていなければ省かれる。 */
  difference?: DifferenceKind
  /** 登録を勧めるか。 */
  recommended: boolean
}

export interface UnavailableCall {
  call: number
  className: string
  method: string
  reason: string
}
