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

import type beans from '../../../../core/src/test/resources/api/beans.json'
import type comparison from '../../../../core/src/test/resources/api/comparison.json'
import type comparisonOutside from '../../../../core/src/test/resources/api/comparison-outside.json'
import type errorCandidates from '../../../../core/src/test/resources/api/error-candidates.json'
import type errorException from '../../../../core/src/test/resources/api/error-exception.json'
import type invocationReturned from '../../../../core/src/test/resources/api/invocation-returned.json'
import type invocationThrew from '../../../../core/src/test/resources/api/invocation-threw.json'
import type methods from '../../../../core/src/test/resources/api/methods.json'
import type record from '../../../../core/src/test/resources/api/record.json'
import type recordScript from '../../../../core/src/test/resources/api/record-script.json'
import type recording from '../../../../core/src/test/resources/api/recording.json'
import type records from '../../../../core/src/test/resources/api/records.json'
import type removed from '../../../../core/src/test/resources/api/removed.json'
import type replay from '../../../../core/src/test/resources/api/replay.json'
import type stubs from '../../../../core/src/test/resources/api/stubs.json'
import type {
  ApiError,
  BeanInfo,
  Comparison,
  InvokeReturned,
  InvokeThrew,
  MethodInfo,
  RecordDetail,
  RecordingState,
  RecordList,
  RecordScript,
  ReplayPlan,
  StubList,
} from '../types'

// サーバの応答の見本を types.ts の型と比べ、項目の名前や型の食い違いを、型検査で見つける。動かすものはない。
// 見本が本物の応答と同じことは、core のテスト(ApiSampleTest)で確かめる。

/**
 * 型にある項目を、'.stubs.failed: number' のような文字列の union で並べたもの。省ける項目も、union や配列の要素の一部にしかない項目も並ぶ
 * (見本では、一緒に付かない項目を、配列の要素に分けてある)。文字列の union は、JSON の import では string になるので、区別しない。
 *
 * @template Outer 囲む型。例外の原因のように、いつまでも続くものは、1つ内側までにする
 */
type Fields<T, Outer = never> =
  T extends string ? ': string'
  : T extends number ? ': number'
  : T extends boolean ? ': boolean'
  : T extends (infer E)[] ? Fields<E, Outer>
  : T extends object ? { [K in keyof T & string]-?: NonNullable<T[K]> extends Outer ? never : `.${K}${Fields<T[K], T>}` }[keyof T & string]
  : never

/** 型の項目が、見本にすべてあること。なければ、その項目がエラーに出る。見本にだけある項目は、画面が使わないものなので、構わない。 */
type Check<Declared extends Sample, Sample> = Declared

export type Checks = [
  Check<Fields<{ beans: BeanInfo[] }>, Fields<typeof beans>>,
  Check<Fields<Comparison>, Fields<typeof comparison | typeof comparisonOutside>>,
  Check<Fields<ApiError>, Fields<typeof errorCandidates | typeof errorException>>,
  Check<Fields<InvokeReturned>, Fields<typeof invocationReturned>>,
  Check<Fields<InvokeThrew>, Fields<typeof invocationThrew>>,
  Check<Fields<{ methods: MethodInfo[] }>, Fields<typeof methods>>,
  Check<Fields<RecordDetail>, Fields<typeof record>>,
  Check<Fields<RecordScript>, Fields<typeof recordScript>>,
  Check<Fields<RecordingState>, Fields<typeof recording>>,
  Check<Fields<RecordList>, Fields<typeof records>>,
  Check<Fields<{ removed: number }>, Fields<typeof removed>>,
  Check<Fields<ReplayPlan>, Fields<typeof replay>>,
  Check<Fields<StubList>, Fields<typeof stubs>>,
]
