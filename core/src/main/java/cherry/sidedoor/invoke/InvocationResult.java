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

package cherry.sidedoor.invoke;

import org.jspecify.annotations.Nullable;

/**
 * 呼出しの結果。
 *
 * @param className 対象クラスの名前
 * @param method 呼び出したメソッドの正規の表記
 * @param value 戻り値。非同期のメソッドでは、終わったときの値。例外を投げたとき、{@code void} のときは null
 * @param thrown 呼び出したメソッドが投げた例外。非同期のメソッドでは、失敗の原因か、待っても終わらなかったことを含む。正常に戻ったときは null
 */
public record InvocationResult(String className, String method, @Nullable Object value, @Nullable Throwable thrown) {
}
