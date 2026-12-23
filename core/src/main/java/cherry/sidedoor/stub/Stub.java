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

package cherry.sidedoor.stub;

import java.lang.reflect.Method;

import cherry.sidedoor.resolve.MethodNotation;

/**
 * 登録されたスタブ。
 *
 * @param type 登録時に指定されたクラス
 * @param method 対象のメソッド。継承したメソッドのときは、{@code type} の親で宣言されている
 * @param script 戻り値を作るスクリプト
 */
public record Stub(Class<?> type, Method method, String script) {

    public String className() {
        return type.getName();
    }

    /** メソッドの正規の表記。 */
    public String notation() {
        return MethodNotation.canonical(method);
    }
}
