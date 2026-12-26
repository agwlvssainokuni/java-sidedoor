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

/** スクリプトから呼ぶ {@code copy(値, {項目: 新しい値})}。 */
final class CopyFunction implements ScriptFunction {

    private static final String USAGE = "copy は、copy(proceed(), {price: 0}) のように、Java のオブジェクトと、変える項目の値を渡してください";

    private final ObjectMaker maker;

    CopyFunction(ObjectMaker maker) {
        this.maker = maker;
    }

    @Override
    public String name() {
        return "copy";
    }

    @Override
    public String example() {
        return "copy(値, {…})";
    }

    @Override
    public Object execute(Value... arguments) {
        if (arguments.length != 2) {
            throw new MisuseException(USAGE);
        }
        Object source = ScriptFunction.toJava(arguments[0]);
        if (source == null) {
            throw new MisuseException("copy に渡した値が null です。null のことがあるときは、値 === null ? null : copy(値, {…}) のように分けてください");
        }
        Map<?, ?> changes = ScriptFunction.toFields(arguments[1]);
        if (!arguments[0].isHostObject() || changes == null) {
            throw new MisuseException(USAGE);
        }
        return maker.copy(source, changes);
    }
}
