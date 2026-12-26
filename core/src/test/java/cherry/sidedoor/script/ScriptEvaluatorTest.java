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

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;
import static org.assertj.core.api.Assertions.assertThatNoException;

import java.io.IOException;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Supplier;
import java.util.stream.Stream;

import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.context.support.StaticApplicationContext;

class ScriptEvaluatorTest {

    private final StaticApplicationContext applicationContext = new StaticApplicationContext();

    private final ScriptEvaluator evaluator = new ScriptEvaluator(applicationContext, getClass().getClassLoader());

    private @Nullable Object eval(String script, @Nullable Object... args) {
        return evaluator.evaluate(script, args).value();
    }

    static Stream<Arguments> values() {
        return Stream.of(
                Arguments.of("null", null),
                Arguments.of("true", true),
                Arguments.of("'a\\u3042'", "aあ"),
                Arguments.of("3", 3),
                Arguments.of("3.0", 3),
                Arguments.of("10n", 10),
                Arguments.of("2147483647", Integer.MAX_VALUE),
                Arguments.of("2147483648", 2147483648L),
                Arguments.of("1e18", 1_000_000_000_000_000_000L),
                Arguments.of("9007199254740993n", 9007199254740993L),
                Arguments.of("2n ** 63n", BigInteger.TWO.pow(63)),
                Arguments.of("-(2n ** 63n)", Long.MIN_VALUE),
                Arguments.of("1.5", 1.5),
                Arguments.of("-0.0", -0.0),
                Arguments.of("0/0", Double.NaN),
                Arguments.of("new Date(0)", Instant.EPOCH),
                Arguments.of("[1, 'a', null, undefined, [2.5]]", Arrays.asList(1, "a", null, null, List.of(2.5))),
                Arguments.of("({a: {b: [1]}})", Map.of("a", Map.of("b", List.of(1)))),
                Arguments.of("new Map([['a', 1], [2, new Date(0)]])", Map.of("a", 1, 2, Instant.EPOCH)),
                Arguments.of("new Set([2, 'a', [1]])", List.of(2, "a", List.of(1))),
                Arguments.of("({a: new Set()})", Map.of("a", List.of())),
                Arguments.of("new (Java.type('java.math.BigDecimal'))('1.10')", new BigDecimal("1.10")),
                Arguments.of("Java.type('java.math.BigInteger').ONE", BigInteger.ONE),
                Arguments.of("Java.type('java.lang.Long').MAX_VALUE", Long.MAX_VALUE),
                Arguments.of("Java.type('java.time.LocalDate').of(2026, 1, 2)", LocalDate.of(2026, 1, 2)),
                Arguments.of("[Java.type('java.time.LocalDate').of(2026, 1, 2)]", List.of(LocalDate.of(2026, 1, 2))),
                Arguments.of("Java.type('java.util.Map').of().get('x')", null));
    }

    @ParameterizedTest
    @MethodSource("values")
    void スクリプトの値をJavaの値にする(String script, @Nullable Object expected) {
        assertThat(eval(script)).isEqualTo(expected);
    }

    @Test
    void オブジェクトのキーの順を保つ() {
        assertThat(eval("({z: 1, a: 2, m: 3})")).isInstanceOfSatisfying(Map.class,
                map -> assertThat(new ArrayList<Object>(map.keySet())).isEqualTo(List.of("z", "a", "m")));
    }

    @ParameterizedTest
    @ValueSource(strings = { "undefined", "", "// コメントだけ", "void 0" })
    void 最上位のundefinedは値なしになる(String script) {
        assertThat(evaluator.evaluate(script)).isEqualTo(new ScriptResult(null, true));
    }

    @ParameterizedTest
    @ValueSource(strings = { "null", "'undefined'", "[undefined]", "Java.type('java.util.Map').of().get('x')", "arg0" })
    void undefined以外は値なしにならない(String script) {
        assertThat(evaluator.evaluate(script, new Object[] { null }).undefined()).isFalse();
    }

    @Test
    void 引数とApplicationContextを参照できる() {
        applicationContext.registerSingleton("list", ArrayList.class);
        assertThat(eval("args.length + ':' + args[1] + ':' + arg0 + ':' + arg1", 1L, "x")).isEqualTo("2:x:1:x");
        assertThat(eval("arg0", 9007199254740993L)).isEqualTo(9007199254740993L);
        assertThat(eval("arg0.add(arg1)", new BigDecimal("0.10"), BigDecimal.ONE)).isEqualTo(new BigDecimal("1.10"));
        assertThat(eval("args.length")).isEqualTo(0);
        assertThat(eval("typeof arg0")).isEqualTo("undefined");
        assertThat(eval("appctx.getBean('list')")).isSameAs(applicationContext.getBean("list"));
    }

    @Test
    void 評価の間で状態を持ち越さない() {
        eval("globalThis.x = 1; var y = 2;");
        assertThat(eval("typeof x + typeof y")).isEqualTo("undefinedundefined");
    }

    @Test
    void 評価の後でもスクリプトで作ったオブジェクトを使える() throws Exception {
        Object callable = eval("new (Java.extend(Java.type('java.util.concurrent.Callable'), {call: () => 'called'}))()");
        System.gc();
        assertThat(callable).isInstanceOf(Callable.class);
        assertThat(((Callable<?>) callable).call()).isEqualTo("called");
    }

    @Test
    void 複数のスレッドから同時に評価できる() throws Exception {
        int threads = 8;
        CountDownLatch start = new CountDownLatch(threads);
        try (ExecutorService executor = Executors.newFixedThreadPool(threads)) {
            List<Future<@Nullable Object>> futures = new ArrayList<>();
            for (int i = 0; i < threads; i++) {
                int n = i;
                futures.add(executor.submit(() -> {
                    start.countDown();
                    start.await();
                    return eval("let s = 0; for (let i = 0; i < 1000; i++) s += arg0; s", n);
                }));
            }
            for (int i = 0; i < threads; i++) {
                assertThat(futures.get(i).get()).isEqualTo(i * 1000);
            }
        }
    }

    /** 共通の {@code ForkJoinPool} などのスレッドでは、コンテキストクラスローダーから対象アプリのクラスが見えない。 */
    @Test
    void コンテキストクラスローダーが異なるスレッドでも対象アプリのクラスを使える() throws Exception {
        AtomicReference<@Nullable Object> result = new AtomicReference<>();
        Thread thread = Thread.ofPlatform().unstarted(() -> {
            try {
                result.set(eval("Java.type('" + ScriptEvaluator.class.getName() + "').class.getSimpleName()"));
            } catch (ScriptException e) {
                result.set(e);
            }
        });
        thread.setContextClassLoader(ClassLoader.getPlatformClassLoader());
        thread.start();
        thread.join();
        assertThat(result.get()).isEqualTo("ScriptEvaluator");
    }

    @Test
    void 仮想スレッドで評価できる() throws Exception {
        try (ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor()) {
            assertThat(executor.submit(() -> eval("1 + 1")).get()).isEqualTo(2);
        }
    }

    @Test
    void JavaScriptのエラーはメッセージと位置が分かる() {
        assertThatExceptionOfType(ScriptException.class).isThrownBy(() -> eval("\n  foo.bar()"))
                .withMessageContaining("ReferenceError: foo is not defined")
                .withMessageContaining("script.js:2:3")
                .satisfies(e -> assertThat(e.hostException()).isNull());
        assertThatExceptionOfType(ScriptException.class).isThrownBy(() -> eval("1;\nthrow new Error('だめ');"))
                .withMessageContaining("Error: だめ")
                .withMessageContaining("script.js:2:");
    }

    @Test
    void Javaの例外は元の例外を取り出せる() {
        assertThatExceptionOfType(ScriptException.class)
                .isThrownBy(() -> eval("throw new (Java.type('java.io.IOException'))('io')"))
                .withMessageContaining("java.io.IOException: io")
                .satisfies(e -> assertThat(e.hostException()).isExactlyInstanceOf(IOException.class).hasMessage("io"));
        assertThatExceptionOfType(ScriptException.class)
                .isThrownBy(() -> eval("Java.type('java.lang.Integer').parseInt('zz')"))
                .satisfies(e -> assertThat(e.hostException()).isExactlyInstanceOf(NumberFormatException.class));
    }

    @ParameterizedTest
    @ValueSource(strings = { "var o = {}; o.self = o; o", "var a = []; a.push([a]); a", "Symbol('x')", "(x) => x",
            "[1].map", "class A {}; A", "new Error('x')", "Promise.resolve(1)", "(async () => 1)()", "[1].values()",
            "(function* () { yield 1 })()", "new Date(NaN)", "/a/", "new ArrayBuffer(3)", "new WeakMap()", "Math" })
    void Javaの値にできない値はエラーになる(String script) {
        assertThatExceptionOfType(ScriptException.class).isThrownBy(() -> eval(script));
        assertThatExceptionOfType(ScriptException.class).as("入れ子")
                .isThrownBy(() -> eval(script.replaceFirst("(?s)([^;]*)$", " [{x: ($1)}]")));
    }

    /** 項目を JavaScript のオブジェクトのように読む書き間違い。 */
    @ParameterizedTest
    @ValueSource(strings = { "arg0.name", "[arg0.name]", "({x: arg0.name})", "({name: arg0.name})", "new Map([[1, arg0.name]])" })
    void Javaのメソッドを呼び出さずに値にすると書き方を示す(String script) {
        assertThatExceptionOfType(ScriptException.class).isThrownBy(() -> evaluator.evaluate(script, new Person("a")))
                .withMessage("Java のメソッドは、値にできません: %s.name。name() のように、括弧を付けて呼び出してください"
                        .formatted(Person.class.getName()))
                .satisfies(e -> assertThat(e.hostException()).isNull());
    }

    @Test
    void Javaのオブジェクトを展開して写そうとすると書き方を示す() {
        assertThatExceptionOfType(ScriptException.class)
                .isThrownBy(() -> evaluator.evaluate("({...arg0, name: 'b'})", new Person("a")))
                .withMessageContaining("{ ...値 } で写せません");
        assertThat(evaluator.evaluate("({...{x: 1}, hashCode: 2})").value()).isEqualTo(Map.of("x", 1, "hashCode", 2));
    }

    public record Person(String name) {
    }

    /** 関数型インタフェースの値も呼び出せるが、メソッドとは違い、そのまま値になる。 */
    @Test
    void 呼び出せるJavaの値はそのまま渡す() {
        Supplier<String> supplier = () -> "a";
        assertThat(evaluator.evaluate("arg0", supplier).value()).isSameAs(supplier);
        assertThat(eval("Java.type('java.lang.Integer')")).isEqualTo(Integer.class);
    }

    @Test
    void クラスのインスタンスやProxyは普通のオブジェクトとして扱う() {
        assertThat(eval("class A { constructor() { this.x = 1 } }; new A()")).isEqualTo(Map.of("x", 1));
        assertThat(eval("new Proxy({a: 1}, {})")).isEqualTo(Map.of("a", 1));
        assertThat(eval("Object.create(null, {a: {value: 1, enumerable: true}})")).isEqualTo(Map.of("a", 1));
        assertThat(eval("new Uint8Array([1, 2])")).isEqualTo(List.of(1, 2));
        assertThat(eval("Object.prototype.toString = () => 'x'; [new Set([1])]")).isEqualTo(List.of(List.of(1)));
    }

    @Test
    void 同じオブジェクトを複数回参照しても循環とはみなさない() {
        Map<String, Object> shared = new LinkedHashMap<>(Map.of("x", 1));
        assertThat(eval("var o = {x: 1}; [o, {y: o}]")).isEqualTo(List.of(shared, Map.of("y", shared)));
    }

    @Test
    void 構文検査は評価しない() {
        assertThatNoException().isThrownBy(() -> evaluator.checkSyntax("throw new Error('評価された')"));
        assertThatExceptionOfType(ScriptException.class).isThrownBy(() -> evaluator.checkSyntax("1;\nvar x = ;"))
                .withMessageStartingWith("SyntaxError: script.js:2:");
        assertThatExceptionOfType(ScriptException.class)
                .isThrownBy(() -> evaluator.checkSyntax("function f() { return 1 1 }"));
    }
}
