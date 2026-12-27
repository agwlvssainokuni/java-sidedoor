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

import org.jspecify.annotations.Nullable;

import cherry.sidedoor.resolve.MethodNotation;

/** 登録されたスタブ。登録するたびに別のものになり、動いた回数も数え直す。 */
public final class Stub {

    private final Class<?> type;

    private final Method method;

    private final String name;

    private final String script;

    private final @Nullable String ineffective;

    private final LongAdder runs = new LongAdder();

    private final LongAdder replaced = new LongAdder();

    private final LongAdder failed = new LongAdder();

    private final LongAdder skipped = new LongAdder();

    private volatile @Nullable String failure;

    Stub(Class<?> type, Method method, String name, String script, @Nullable String ineffective) {
        this.type = type;
        this.method = method;
        this.name = name;
        this.script = script;
        this.ineffective = ineffective;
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

    /** 登録したときに、確実に効かないと分かった理由。分からなかったか、効くと分かれば null。 */
    public @Nullable String ineffective() {
        return runs() + skipped() > 0 ? null : ineffective;
    }

    /** スクリプトを動かした回数。失敗したときや、{@code proceed()} の結果をそのまま返したときも数える。 */
    public long runs() {
        return runs.sum();
    }

    /** 結果を差し替えた回数。{@link #runs()} のうち、{@code proceed()} の結果をそのまま返した回と、失敗した回を除く。わざと投げた例外は含める。 */
    public long replaced() {
        return replaced.sum();
    }

    /** スクリプトが失敗した回数。書き間違いや、戻り値の型に変換できない値など。わざと投げた例外は含めない。 */
    public long failed() {
        return failed.sum();
    }

    /** 最後に失敗した理由。失敗していなければ null。 */
    public @Nullable String failure() {
        return failure;
    }

    /** 同じ呼出しで、先に動くスタブが次へ進まなかったので、動かなかった回数。{@link #runs()} には含めない。 */
    public long skipped() {
        return skipped.sum();
    }

    void countRun() {
        runs.increment();
    }

    void countReplaced() {
        replaced.increment();
    }

    void countFailed(@Nullable String reason) {
        failure = reason;
        failed.increment();
    }

    void countSkipped() {
        skipped.increment();
    }
}
