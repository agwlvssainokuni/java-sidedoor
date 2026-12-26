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

import java.util.Map;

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

    /**
     * 引数を、項目の名前と値にする。
     *
     * @return 項目の名前と値を書いたものでなければ null
     * @throws MisuseException 値のない({@code undefined} の)項目があるとき。取得メソッドを呼び忘れたことが多い
     */
    static @Nullable Map<?, ?> toFields(Value argument) {
        if (!(toJava(argument) instanceof Map<?, ?> fields)) {
            return null;
        }
        if (!argument.isHostObject()) {
            for (String name : argument.getMemberKeys()) {
                if (ScriptValues.isUndefined(argument.getMember(name))) {
                    throw new MisuseException("項目 %s の値が undefined です。null にするなら null と書いてください。Java の値の項目を読むときは、getName() のように、メソッドを呼んでください"
                            .formatted(name));
                }
            }
        }
        return fields;
    }
}
