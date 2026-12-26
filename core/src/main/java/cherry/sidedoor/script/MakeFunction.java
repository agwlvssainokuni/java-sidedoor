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
 * スクリプトから呼ぶ {@code make("クラス名", {項目: 値})}。
 *
 * <p>コンテキストやその値を持たない。コンテキストに登録した関数から参照すると、評価の後も回収されなくなる。
 */
final class MakeFunction implements ProxyExecutable {

    private static final String USAGE = "make は、make(\"a.b.Customer\", {id: 1, name: \"bob\"}) のように、クラスの完全修飾名と項目の値を渡してください";

    private final ObjectMaker maker;

    MakeFunction(ObjectMaker maker) {
        this.maker = maker;
    }

    @Override
    public Object execute(Value... arguments) {
        if (arguments.length == 0 || arguments.length > 2 || !arguments[0].isString()) {
            throw new MisuseException(USAGE);
        }
        Object values = arguments.length == 1 ? Map.of() : toJava(arguments[1]);
        if (!(values instanceof Map<?, ?> map)) {
            throw new MisuseException(USAGE);
        }
        return maker.make(arguments[0].asString(), map);
    }

    private static @Nullable Object toJava(Value value) {
        try {
            return new ScriptValues(value.getContext()).toJava(value);
        } catch (ScriptException e) {
            throw new MisuseException(String.valueOf(e.getMessage()), e);
        }
    }
}
