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
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.time.LocalDate;
import java.util.AbstractList;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;
import java.util.stream.Stream;

import org.aspectj.lang.ProceedingJoinPoint;
import org.aspectj.lang.annotation.Around;
import org.aspectj.lang.annotation.Aspect;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedClass;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.slf4j.LoggerFactory;
import org.springframework.aop.support.AopUtils;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.EnableAspectJAutoProxy;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;

import cherry.sidedoor.resolve.ClassResolver;
import cherry.sidedoor.script.ScriptEvaluator;
import cherry.sidedoor.script.ValueConverter;
import cherry.sidedoor.stub.StubProceedTest.CglibConfig;
import cherry.sidedoor.stub.StubProceedTest.JdkConfig;

/** スタブのスクリプトから、元の処理を {@code proceed()} で呼ぶ。CGLIB プロキシと JDK プロキシの両方で確かめる。 */
@ParameterizedClass(name = "{0}")
@ValueSource(classes = { CglibConfig.class, JdkConfig.class })
public class StubProceedTest {

    public record Dto(Long id) {
    }

    interface Target {

        /** 引数をそのまま返す。 */
        @Nullable Object echo(@Nullable Object value);

        long add(long a, long b);

        float floatValue(float value);

        char charValue(char value);

        BigDecimal decimal(BigDecimal value);

        List<Dto> dtos(Supplier<List<Dto>> supplier);

        /** 行儀の悪い、空の Optional の代わりに null を返すメソッド。 */
        Optional<String> nullOptional();

        Thread thread();

        void nothing();

        void throwing(Throwable e) throws IOException;

        String throwingValue(Throwable e) throws IOException;

        /** 自身のプロキシを通して、{@code n} 回まで再帰する。 */
        int depth(int n);

        /** 自身のプロキシを通して、{@link #throwingValue} を呼ぶ。 */
        String callThrowingValue(Throwable e) throws IOException;
    }

    static class Service implements Target {

        private final AtomicInteger count;

        private final ObjectProvider<Target> self;

        Service(AtomicInteger count, ObjectProvider<Target> self) {
            this.count = count;
            this.self = self;
        }

        @Override
        public @Nullable Object echo(@Nullable Object value) {
            count.incrementAndGet();
            return value;
        }

        @Override
        public long add(long a, long b) {
            count.incrementAndGet();
            return a + b;
        }

        @Override
        public float floatValue(float value) {
            return value;
        }

        @Override
        public char charValue(char value) {
            return value;
        }

        @Override
        public BigDecimal decimal(BigDecimal value) {
            return value;
        }

        @Override
        public List<Dto> dtos(Supplier<List<Dto>> supplier) {
            return supplier.get();
        }

        @Override
        public Optional<String> nullOptional() {
            return null;
        }

        @Override
        public Thread thread() {
            return Thread.currentThread();
        }

        @Override
        public void nothing() {
            count.incrementAndGet();
        }

        @Override
        public void throwing(Throwable e) throws IOException {
            throwingValue(e);
        }

        @Override
        public String throwingValue(Throwable e) throws IOException {
            switch (e) {
                case IOException checked -> throw checked;
                case RuntimeException unchecked -> throw unchecked;
                case Error error -> throw error;
                default -> throw new IllegalArgumentException(e);
            }
        }

        @Override
        public int depth(int n) {
            return n == 0 ? 0 : self.getObject().depth(n - 1) + 1;
        }

        @Override
        public String callThrowingValue(Throwable e) throws IOException {
            return self.getObject().throwingValue(e);
        }
    }

    @Aspect
    static class StubAspect {

        @Autowired
        private StubInterception stubs;

        @Around("execution(* cherry.sidedoor.stub.StubProceedTest.Target.*(..))")
        Object around(ProceedingJoinPoint pjp) throws Throwable {
            return stubs.around(pjp);
        }
    }

    abstract static class BaseConfig {

        /** 元の処理が動いた回数。 */
        @Bean
        AtomicInteger count() {
            return new AtomicInteger();
        }

        @Bean
        Service service(AtomicInteger count, ObjectProvider<Target> self) {
            return new Service(count, self);
        }

        @Bean
        StubAspect stubAspect() {
            return new StubAspect();
        }

        @Bean
        ScriptEvaluator scriptEvaluator(AnnotationConfigApplicationContext context) {
            return new ScriptEvaluator(context, getClass().getClassLoader());
        }

        @Bean
        StubRegistry registry(AnnotationConfigApplicationContext context, ScriptEvaluator evaluator) {
            return new StubRegistry(new ClassResolver(context.getClassLoader()), evaluator);
        }

        @Bean
        StubInterception stubInterception(StubRegistry registry, ScriptEvaluator evaluator) {
            return new StubInterception(registry, evaluator, new ValueConverter(getClass().getClassLoader()));
        }
    }

    @Configuration
    @EnableAspectJAutoProxy(proxyTargetClass = true)
    static class CglibConfig extends BaseConfig {
    }

    @Configuration
    @EnableAspectJAutoProxy(proxyTargetClass = false)
    static class JdkConfig extends BaseConfig {
    }

    private final Class<?> config;

    private AnnotationConfigApplicationContext context;

    private StubRegistry registry;

    private Target target;

    private AtomicInteger count;

    public StubProceedTest(Class<?> config) {
        this.config = config;
    }

    @BeforeEach
    void setUp() {
        context = new AnnotationConfigApplicationContext(config);
        registry = context.getBean(StubRegistry.class);
        target = context.getBean(Target.class);
        count = context.getBean(AtomicInteger.class);
        assertThat(AopUtils.isJdkDynamicProxy(target)).isEqualTo(config == JdkConfig.class);
    }

    @AfterEach
    void tearDown() {
        context.close();
    }

    private void stub(String method, String script) {
        registry.register(Target.class.getName(), method, script);
    }

    @Test
    void 元の処理を呼んで戻り値を使える() {
        stub("add", "proceed() * 10");
        assertThat(target.add(1, 2)).isEqualTo(30);
        stub("decimal", "proceed().negate()");
        assertThat(target.decimal(new BigDecimal("1.10"))).isEqualTo(new BigDecimal("-1.10"));
        assertThat(count).hasValue(1);
    }

    @Test
    void 呼ばなくても何度呼んでもよい() {
        stub("add", "9999");
        assertThat(target.add(1, 2)).isEqualTo(9999);
        assertThat(count).hasValue(0);
        stub("add", "proceed() + proceed() + proceed()");
        assertThat(target.add(1, 2)).isEqualTo(9);
        assertThat(count).hasValue(3);
    }

    @Test
    void 元の引数のまま同じスレッドで動く() {
        stub("add", "args[0] = 100; arg0 = 100; proceed()");
        assertThat(target.add(1, 2)).isEqualTo(3);
        stub("thread", "proceed()");
        assertThat(target.thread()).isSameAs(Thread.currentThread());
    }

    @Test
    void voidのメソッドでも使える() {
        stub("nothing", "proceed()");
        target.nothing();
        assertThat(count).hasValue(1);
        stub("nothing", "undefined");
        target.nothing();
        assertThat(count).hasValue(1);
    }

    @ParameterizedTest
    @ValueSource(strings = { "proceed(arg0)", "proceed(undefined)", "proceed(...args)" })
    void 引数を渡すとスクリプトのエラーになる(String script) {
        stub("echo", "\n" + script);
        assertThatExceptionOfType(StubExecutionException.class).isThrownBy(() -> target.echo("x"))
                .withMessageContaining("Target#echo(java.lang.Object)")
                .withMessageContaining("proceed に引数は渡せません")
                .withMessageContaining("script.js:2:1");
        assertThat(count).hasValue(0);
    }

    /** 丸括弧を書き忘れたときに、関数を表すオブジェクトが戻り値にならないこと。 */
    @ParameterizedTest
    @ValueSource(strings = { "proceed", "[proceed]", "({id: proceed})" })
    void 関数そのものは戻り値にできない(String script) {
        stub("echo", script);
        assertThatExceptionOfType(StubExecutionException.class).isThrownBy(() -> target.echo("x"))
                .withMessageContaining("proceed()");
    }

    @Test
    void スクリプトで宣言した同じ名前の変数が優先される() {
        stub("add", "const proceed = () => 5; proceed()");
        assertThat(target.add(1, 2)).isEqualTo(5);
        stub("add", "function proceed(a) { return a }; proceed(6)");
        assertThat(target.add(1, 2)).isEqualTo(6);
        assertThat(count).hasValue(0);
    }

    static Stream<Arguments> values() {
        return Stream.of(1, 5L, Long.MAX_VALUE, Long.MIN_VALUE,
                9007199254740993L, (short) 3, (byte) 4, 0.1f, 5.0f, Float.NaN, 0.1, 5.0, -0.0, Double.NaN,
                Double.MAX_VALUE, true, 'c', '\0', "文字列", "", BigInteger.ONE, BigInteger.TWO.pow(70),
                new BigDecimal("1.10"), LocalDate.of(2026, 1, 2), Thread.State.NEW, Optional.empty(),
                Optional.of(5L), new int[] { 1 }, new Object[] { 1L }, new ArrayList<>(List.of(1L)), Map.of("a", 1L),
                new Dto(1L), Dto.class, new Object(), null).map(Arguments::of);
    }

    /** 戻り値の型が {@code Object} なので、変換すると Long が Integer になるなど、値の型が変わる。 */
    @ParameterizedTest
    @MethodSource("values")
    void 元の処理の戻り値はそのまま返る(@Nullable Object value) {
        for (String script : List.of("proceed()", "const result = proceed(); 1 + 1; result",
                "let result = null; try { result = proceed() } finally { result }")) {
            stub("echo", script);
            assertThat(target.echo(value)).as(script).isSameAs(value);
        }
    }

    @Test
    void 宣言の型がプリミティブ型でも値が変わらない() {
        for (String method : List.of("add", "floatValue", "charValue", "nullOptional")) {
            stub(method, "const result = proceed(); result");
        }
        assertThat(target.add(Long.MAX_VALUE, -1)).isEqualTo(Long.MAX_VALUE - 1);
        assertThat(target.floatValue(0.1f)).isEqualTo(0.1f);
        assertThat(target.floatValue(Float.MIN_VALUE)).isEqualTo(Float.MIN_VALUE);
        assertThat(target.charValue(' ')).isEqualTo(' ');
        assertThat(target.nullOptional()).isNull();
    }

    /** 遅延読込みのコレクションのように、中身に触れられると困るもの。触れられた回数を数える。 */
    static class Lazy extends AbstractList<Dto> {

        private int touched;

        @Override
        public Dto get(int index) {
            touched++;
            return new Dto(1L);
        }

        @Override
        public int size() {
            touched++;
            return 1;
        }
    }

    @Test
    void 元の処理の戻り値の中身には触れない() {
        Lazy lazy = new Lazy();
        stub("dtos", "const first = proceed(); proceed(); first");
        // 値をログに出すだけでも中身に触れるので、ログを出す設定で確かめる。
        Logger logger = (Logger) LoggerFactory.getLogger(StubInterception.class);
        logger.setLevel(Level.TRACE);
        try {
            assertThat((Object) target.dtos(() -> lazy)).isSameAs(lazy);
            assertThat(lazy.touched).isZero();
        } finally {
            logger.setLevel(null);
        }
    }

    @Test
    void 元の処理の戻り値から作った値は宣言の型へ変換する() {
        stub("dtos", "[...proceed(), {id: 2}]");
        assertThat(target.dtos(() -> List.of(new Dto(1L)))).containsExactly(new Dto(1L), new Dto(2L));
        stub("decimal", "proceed(); '2.50'");
        assertThat(target.decimal(BigDecimal.ONE)).isEqualTo(new BigDecimal("2.50"));
        stub("nullOptional", "proceed(); undefined");
        assertThat(target.nullOptional()).isEmpty();
    }

    static List<Throwable> exceptions() {
        return List.of(new IllegalStateException("実行時例外"), new IOException("チェック例外"),
                new AssertionError("Error"), new StackOverflowError("スタック"), new OutOfMemoryError("メモリ"));
    }

    @ParameterizedTest
    @MethodSource("exceptions")
    void 元の処理の例外は同じインスタンスが届く(Throwable e) {
        for (String script : List.of("proceed()", "try { proceed() } catch (e) { throw e }",
                "try { proceed() } finally { 1 }",
                "Java.type('java.util.List').of(1).forEach(x => proceed())")) {
            stub("throwing", script);
            assertThatThrownBy(() -> target.throwing(e)).as(script).isSameAs(e);
            stub("throwingValue", script);
            assertThatThrownBy(() -> target.throwingValue(e)).as(script).isSameAs(e);
        }
    }

    @ParameterizedTest
    @MethodSource("exceptions")
    void 元の処理の例外を捕まえて値を返せる(Throwable e) throws IOException {
        stub("throwingValue", """
                try {
                    proceed()
                } catch (e) {
                    [e instanceof Java.type('%s'), e instanceof Java.type('java.sql.SQLException'), e.getMessage()].join()
                }
                """.formatted(e.getClass().getName()));
        assertThat(target.throwingValue(e)).isEqualTo("true,false," + e.getMessage());
    }

    @Test
    void 元の処理の中で同じスタブが再び動く() {
        stub("depth", "proceed() + 10");
        assertThat(target.depth(3)).isEqualTo(43);
    }

    @Test
    void 元の処理の中で別のメソッドのスタブが動く() throws IOException {
        stub("callThrowingValue", "'外側:' + proceed()");
        stub("throwingValue", "try { proceed() } catch (e) { '内側:' + e.getMessage() }");
        assertThat(target.callThrowingValue(new IOException("io"))).isEqualTo("外側:内側:io");

        IOException e = new IOException("io");
        stub("callThrowingValue", "proceed()");
        stub("throwingValue", "proceed()");
        assertThatThrownBy(() -> target.callThrowingValue(e)).isSameAs(e);

        // 内側のスタブのスクリプトのエラーは、外側のスタブからは、元の処理が投げた例外に見える。
        stub("callThrowingValue", "try { proceed() } catch (e) { e.getClass().getSimpleName() }");
        stub("throwingValue", "foo.bar");
        assertThat(target.callThrowingValue(e)).isEqualTo("StubExecutionException");
    }

    @Test
    void 複数のスレッドから同時に使える() throws Exception {
        int threads = 8;
        CountDownLatch start = new CountDownLatch(threads);
        stub("depth", "proceed() + 10");
        stub("add", "const result = proceed(); result");
        try (ExecutorService executor = Executors.newFixedThreadPool(threads)) {
            List<Future<List<Long>>> futures = new ArrayList<>();
            for (int i = 0; i < threads; i++) {
                int n = i;
                futures.add(executor.submit(() -> {
                    start.countDown();
                    start.await();
                    List<Long> results = new ArrayList<>();
                    for (int j = 0; j < 20; j++) {
                        results.add(target.add(n, j) + target.depth(n));
                    }
                    return results;
                }));
            }
            for (int i = 0; i < threads; i++) {
                List<Long> results = futures.get(i).get();
                for (int j = 0; j < 20; j++) {
                    assertThat(results.get(j)).isEqualTo(i + j + i * 11 + 10);
                }
            }
        }
        assertThat(count).hasValue(threads * 20);
    }
}
