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

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;

import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.Test;
import org.springframework.context.support.StaticApplicationContext;

import cherry.sidedoor.ErrorCode;
import cherry.sidedoor.SidedoorException;
import cherry.sidedoor.resolve.ClassResolver;
import cherry.sidedoor.script.ScriptEvaluator;

class StubRegistryTest {

    static class A {

        int run() {
            return 0;
        }

        int run(int a) {
            return a;
        }
    }

    static class B extends A {
    }

    private final StubRegistry registry = new StubRegistry(new ClassResolver(getClass().getClassLoader()),
            new ScriptEvaluator(new StaticApplicationContext(), getClass().getClassLoader()));

    private static void assertFails(ErrorCode code, ThrowingCallable callable) {
        assertThatExceptionOfType(SidedoorException.class).isThrownBy(callable)
                .satisfies(e -> assertThat(e.code()).isEqualTo(code));
    }

    @Test
    void 登録したスタブをクラス名とメソッドの順に返す() {
        registry.register(B.class.getName(), "run()", "1");
        registry.register(A.class.getName(), "run(int)", "2");
        registry.register(A.class.getName(), "run()", "3");
        assertThat(registry.list(null)).extracting(stub -> stub.className() + "#" + stub.notation() + "=" + stub.script())
                .containsExactly(A.class.getName() + "#run()=3", A.class.getName() + "#run(int)=2",
                        B.class.getName() + "#run()=1");
        assertThat(registry.list(B.class.getName())).hasSize(1);
        assertThat(registry.list("no.such.Type")).isEmpty();
    }

    @Test
    void 一括解除は件数を返す() {
        registry.register(A.class.getName(), "run()", "1");
        registry.register(A.class.getName(), "run(int)", "1");
        registry.register(B.class.getName(), "run()", "1");
        assertThat(registry.clear("no.such.Type")).isZero();
        assertThat(registry.clear(A.class.getName())).isEqualTo(2);
        assertThat(registry.clear(null)).isEqualTo(1);
        assertThat(registry.clear(null)).isZero();
    }

    @Test
    void 取得と解除() {
        assertFails(ErrorCode.STUB_NOT_FOUND, () -> registry.get(A.class.getName(), "run()"));
        assertThat(registry.find(A.class.getName(), "run()")).isNull();
        assertThat(registry.remove(A.class.getName(), "run()")).isFalse();
        registry.register(A.class.getName(), "run()", "1");
        assertThat(registry.get(A.class.getName(), "run()").script()).isEqualTo("1");
        assertThat(registry.find(A.class.getName(), "run()")).isSameAs(registry.get(A.class.getName(), "run()"));
        assertThat(registry.remove(A.class.getName(), "run()")).isTrue();
    }

    @Test
    void 登録時に対象と構文を検査し評価はしない() {
        String className = A.class.getName();
        assertFails(ErrorCode.CLASS_NOT_FOUND, () -> registry.register("no.such.Type", "run()", "1"));
        assertFails(ErrorCode.METHOD_NOT_FOUND, () -> registry.register(className, "none", "1"));
        assertFails(ErrorCode.METHOD_AMBIGUOUS, () -> registry.register(className, "run", "1"));
        assertFails(ErrorCode.INVALID_REQUEST, () -> registry.register(className, "run()", " \n"));
        assertFails(ErrorCode.INVALID_REQUEST, () -> registry.register(className, "run()", null));
        assertFails(ErrorCode.SCRIPT_ERROR, () -> registry.register(className, "run()", "var x = ;"));
        assertThat(registry.list(null)).isEmpty();
        registry.register(className, "run()", "throw new Error('評価された')");
    }
}
