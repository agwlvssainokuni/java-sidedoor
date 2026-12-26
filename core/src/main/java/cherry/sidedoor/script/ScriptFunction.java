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

package cherry.sidedoor.script;

import org.graalvm.polyglot.Value;
import org.graalvm.polyglot.proxy.ProxyExecutable;
import org.jspecify.annotations.Nullable;

/**
 * スクリプトから呼べる関数。
 *
 * <p>コンテキストやその値を持たない。コンテキストに登録した関数から参照すると、評価の後も回収されなくなる。
 */
interface ScriptFunction extends ProxyExecutable {

    /** 関数の名前。 */
    String name();

    /** 呼び方の例。 */
    String example();

    /** 引数を Java の値にする。 */
    static @Nullable Object toJava(Value argument) {
        try {
            return new ScriptValues(argument.getContext()).toJava(argument);
        } catch (ScriptException e) {
            throw new MisuseException(String.valueOf(e.getMessage()), e);
        }
    }
}
