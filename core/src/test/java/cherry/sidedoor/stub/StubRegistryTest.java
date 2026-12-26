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
import static org.assertj.core.api.Assertions.tuple;

import java.util.List;

import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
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
        assertThat(registry.find(A.class.getName(), "run()", null)).isNull();
        assertThat(registry.remove(A.class.getName(), "run()")).isFalse();
        registry.register(A.class.getName(), "run()", "1");
        assertThat(registry.get(A.class.getName(), "run()").script()).isEqualTo("1");
        assertThat(registry.find(A.class.getName(), "run()", null)).isSameAs(registry.get(A.class.getName(), "run()"));
        assertThat(registry.remove(A.class.getName(), "run()")).isTrue();
    }

    @Test
    void 同じメソッドに名前で区別して登録でき動かす順に返す() {
        String className = A.class.getName();
        registry.register(className, "run()", "0");
        registry.register(className, "run()", "b", "1");
        registry.register(className, "run()", "10", "2");
        registry.register(className, "run()", "9", "3");
        registry.register(className, "run()", "", "4");
        registry.register(className, "run()", "b", "5");
        assertThat(registry.list(null)).extracting(Stub::name, Stub::script).containsExactly(tuple("10", "2"),
                tuple("9", "3"), tuple("b", "5"), tuple("", "4"));
        assertThat(registry.get(className, "run()", "b")).hasToString(className + "#run()@b");
        assertThat(registry.get(className, "run()")).hasToString(className + "#run()");
        assertFails(ErrorCode.STUB_NOT_FOUND, () -> registry.get(className, "run()", "c"));

        assertThat(registry.remove(className, "run()", "b")).isTrue();
        assertThat(registry.remove(className, "run()", "b")).isFalse();
        assertThat(registry.remove(className, "run()")).isTrue();
        assertThat(registry.list(null)).extracting(Stub::name).containsExactly("10", "9");
        assertThat(registry.clear(null)).isEqualTo(2);
    }

    /** ファイル名にもするため。 */
    @ParameterizedTest
    @ValueSource(strings = { "a/b", "a\\b", "a:b", "a*", "a?", "\"a\"", "<a", "a>", "a|b", "a\nb", " a", "a ", "\u3000a", "a.", ".", " " })
    void ファイル名に使えない名前は断る(String name) {
        assertFails(ErrorCode.INVALID_REQUEST, () -> registry.register(A.class.getName(), "run()", name, "1"));
        assertThat(registry.list(null)).isEmpty();
    }

    /** 違う名前が同じものになり、片方が黙って消えるため。 */
    @Test
    void 文字化けした名前は断る() {
        assertThatExceptionOfType(SidedoorException.class)
                .isThrownBy(() -> registry.register(A.class.getName(), "run()", "注文\uFFFD\uFFFD", "1"))
                .withMessage("スタブの名前が文字化けしています: 注文\uFFFD\uFFFD。文字コードの設定を UTF-8 にしてください")
                .satisfies(e -> assertThat(e.code()).isEqualTo(ErrorCode.INVALID_REQUEST));
        assertThat(registry.list(null)).isEmpty();
    }

    @Test
    void 名前には日本語や記号を使え長さに上限がある() {
        for (String name : List.of("注文 A-001", "01-更新を取り消す", "a@b.c", "(1)", "x".repeat(100))) {
            assertThat(registry.register(A.class.getName(), "run()", name, "1").name()).isEqualTo(name);
        }
        assertFails(ErrorCode.INVALID_REQUEST,
                () -> registry.register(A.class.getName(), "run()", "x".repeat(101), "1"));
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
