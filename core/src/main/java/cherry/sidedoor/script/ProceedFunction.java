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

import java.util.ArrayList;
import java.util.List;

import org.graalvm.polyglot.Value;
import org.graalvm.polyglot.proxy.ProxyExecutable;
import org.jspecify.annotations.Nullable;

/** スタブのスクリプトから呼ぶ {@code proceed}。元の処理を行い、返した値を覚えておく。 */
final class ProceedFunction implements ProxyExecutable {

    /** 呼び方の誤り。元の処理が投げた例外と区別し、スクリプトのエラーにする。 */
    static final class MisuseException extends RuntimeException {

        private static final long serialVersionUID = 1L;

        MisuseException(String message) {
            super(message);
        }
    }

    private final OriginalCall original;

    private final List<@Nullable Object> results = new ArrayList<>();

    ProceedFunction(OriginalCall original) {
        this.original = original;
    }

    /** これまでに元の処理が返した値。 */
    List<@Nullable Object> results() {
        return results;
    }

    @Override
    public @Nullable Object execute(Value... arguments) {
        if (arguments.length > 0) {
            throw new MisuseException("proceed に引数は渡せません(元の処理は、元の引数のまま動きます)");
        }
        try {
            Object result = original.proceed();
            results.add(result);
            return result;
        } catch (Throwable e) {
            throw sneakyThrow(e);
        }
    }

    /** チェック例外も、別の例外に包まずに投げる。 */
    @SuppressWarnings("unchecked")
    private static <E extends Throwable> RuntimeException sneakyThrow(Throwable e) throws E {
        throw (E) e;
    }
}
