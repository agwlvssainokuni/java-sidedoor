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
import java.util.concurrent.atomic.LongAdder;

import cherry.sidedoor.resolve.MethodNotation;

/** 登録されたスタブ。登録するたびに別のものになり、動いた回数も数え直す。 */
public final class Stub {

    private final Class<?> type;

    private final Method method;

    private final String name;

    private final String script;

    private final LongAdder runs = new LongAdder();

    private final LongAdder replaced = new LongAdder();

    Stub(Class<?> type, Method method, String name, String script) {
        this.type = type;
        this.method = method;
        this.name = name;
        this.script = script;
    }

    /** 登録時に指定されたクラス。 */
    public Class<?> type() {
        return type;
    }

    /** 対象のメソッド。継承したメソッドのときは、{@link #type()} の親で宣言されている。 */
    public Method method() {
        return method;
    }

    /** 同じメソッドのほかのスタブと区別する名前。なければ空文字。 */
    public String name() {
        return name;
    }

    /** 戻り値を作るスクリプト。 */
    public String script() {
        return script;
    }

    public String className() {
        return type.getName();
    }

    /** メソッドの正規の表記。 */
    public String notation() {
        return MethodNotation.canonical(method);
    }

    @Override
    public String toString() {
        return className() + "#" + new StubFileName(notation(), name);
    }

    /** スクリプトを動かした回数。失敗したときや、{@code proceed()} の結果をそのまま返したときも数える。 */
    public long runs() {
        return runs.sum();
    }

    /** 結果を差し替えた回数。{@link #runs()} のうち、{@code proceed()} の結果をそのまま返した回を除く。スクリプトが失敗したときは、差し替えたと数える。 */
    public long replaced() {
        return replaced.sum();
    }

    void countRun() {
        runs.increment();
    }

    void countReplaced() {
        replaced.increment();
    }
}
