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

package cherry.sidedoor.invoke;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;

import java.io.IOException;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.Callable;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Future;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.Supplier;

import org.aopalliance.intercept.MethodInterceptor;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.aop.framework.ProxyFactory;
import org.springframework.aop.framework.autoproxy.BeanNameAutoProxyCreator;
import org.springframework.aop.support.AopUtils;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import cherry.sidedoor.ErrorCode;
import cherry.sidedoor.SidedoorException;
import cherry.sidedoor.resolve.BeanResolver;
import cherry.sidedoor.resolve.ClassResolver;
import cherry.sidedoor.resolve.sub.NarrowParent;
import cherry.sidedoor.resolve.sub.PackagePrivateParent;
import cherry.sidedoor.resolve.sub.WideningParent;
import cherry.sidedoor.script.ScriptEvaluator;
import cherry.sidedoor.script.ValueConverter;

class MethodInvokerTest {

    static final List<String> INTERCEPTED = new ArrayList<>();

    record Dto(Long id, @Nullable LocalDate date) {
    }

    interface Repository<T> {

        T find(T key);

        default String describe(T key) {
            return "default:" + key;
        }
    }

    @SuppressWarnings("unused")
    static class Service implements Repository<String> {

        private final String field = "field";

        @Override
        public String find(String key) {
            return field + ":" + key;
        }

        public long add(long a, Long b) {
            return a + b;
        }

        public @Nullable Object echo(@Nullable Object value) {
            return value;
        }

        public String describeOptional(Optional<String> value) {
            return value.isPresent() ? "present" : "empty";
        }

        public Dto dto(Dto dto, List<Dto> list, Map<String, BigDecimal> map) {
            return new Dto(dto.id() + list.getFirst().id() + map.get("x").longValueExact(), dto.date());
        }

        public String varargs(String first, int... rest) {
            return first + rest.length;
        }

        public void nothing() {
        }

        String packagePrivateMethod() {
            return field;
        }

        protected String protectedMethod() {
            return field;
        }

        private String privateMethod() {
            return field;
        }

        public final String finalMethod() {
            return field;
        }

        static String staticMethod(int value) {
            return "static" + value;
        }

        public void throwChecked() throws IOException {
            throw new IOException("checked", new IllegalStateException("cause"));
        }

        public void throwError() {
            throw new AssertionError("error");
        }
    }

    static class SubService extends Service {
    }

    /** テストで決めたものを返す、非同期のメソッド。 */
    static class AsyncService {

        private Object returned = "";

        public Object start() {
            return returned;
        }
    }

    static class BrokenClass {

        static final int VALUE = Integer.parseInt("x");

        static void run() {
        }
    }

    interface Handler<T> {

        String handle(T value);

        default String handleAll(List<T> values) {
            return "all:" + values.stream().map(this::handle).toList();
        }
    }

    static class DtoHandler implements Handler<Dto> {

        @Override
        public String handle(Dto value) {
            return "dto" + value.id();
        }
    }

    interface DtoHandlerRepository extends Handler<Dto> {
    }

    /** Spring Data のリポジトリのように、型変数がプロキシのインタフェースでだけ決まるもの。 */
    static class GenericHandler<T> implements Handler<T> {

        @Override
        public String handle(T value) {
            return value.getClass().getSimpleName();
        }
    }

    static class Echo<T> {

        public String echo(T value) {
            return value.getClass().getSimpleName() + ":" + value;
        }
    }

    interface LongEcho {

        String echo(Long value);
    }

    /** 継承した総称型のメソッドを、総称型でないインタフェースで公開する。 */
    static class ExposedEcho extends Echo<Long> implements LongEcho {
    }

    /** 継承した {@code echo(Long)} と、引数が {@code long} であることだけが違うメソッドを宣言する。 */
    static class PrimitiveEcho extends Echo<Long> implements LongEcho {

        public String echo(long value) {
            return "long:" + value;
        }
    }

    interface Described {

        default String describe(String value) {
            return "default:" + value;
        }
    }

    static class DescribedChild extends PackagePrivateParent implements Described {
    }

    static class WidenedChild extends WideningParent {
    }

    static class FinalEcho<T> {

        public final String echo(T value) {
            return "final:" + value;
        }
    }

    interface DefaultEcho {

        default String echo(Long value) {
            return "default:" + value;
        }
    }

    /** インタフェースのメソッドを通した呼出しは、{@code echo(Long)} の bridge で横取りできる。 */
    static class FinalEchoChild extends FinalEcho<Long> implements DefaultEcho {
    }

    @Configuration
    static class Config {

        @Bean
        WidenedChild cglibWidened() {
            return new WidenedChild();
        }

        @Bean
        FinalEchoChild cglibFinal() {
            return new FinalEchoChild();
        }

        @Bean
        DescribedChild plainDescribed() {
            return new DescribedChild();
        }

        @Bean
        DescribedChild cglibDescribed() {
            return new DescribedChild();
        }

        @Bean
        DescribedChild jdkDescribed() {
            return new DescribedChild();
        }

        @Bean
        PrimitiveEcho plainPrimitive() {
            return new PrimitiveEcho();
        }

        @Bean
        PrimitiveEcho cglibPrimitive() {
            return new PrimitiveEcho();
        }

        @Bean
        PrimitiveEcho jdkPrimitive() {
            return new PrimitiveEcho();
        }

        @Bean
        ExposedEcho plainEcho() {
            return new ExposedEcho();
        }

        @Bean
        ExposedEcho cglibEcho() {
            return new ExposedEcho();
        }

        @Bean
        ExposedEcho jdkEcho() {
            return new ExposedEcho();
        }

        @Bean
        Service plain() {
            return new Service();
        }

        @Bean
        Service cglib() {
            return new Service();
        }

        @Bean
        Service jdk() {
            return new Service();
        }

        @Bean
        SubService sub() {
            return new SubService();
        }

        @Bean
        AsyncService async() {
            return new AsyncService();
        }

        @Bean
        DtoHandler plainHandler() {
            return new DtoHandler();
        }

        @Bean
        DtoHandler cglibHandler() {
            return new DtoHandler();
        }

        @Bean
        DtoHandler jdkHandler() {
            return new DtoHandler();
        }

        @Bean
        Object repositoryHandler() {
            ProxyFactory factory = new ProxyFactory(new GenericHandler<Dto>());
            factory.setInterfaces(DtoHandlerRepository.class);
            return factory.getProxy();
        }

        @Bean
        static MethodInterceptor recorder() {
            return invocation -> {
                INTERCEPTED.add(invocation.getMethod().getName());
                return invocation.proceed();
            };
        }

        @Bean
        static BeanNameAutoProxyCreator jdkProxies() {
            return proxies("jdk*", false);
        }

        @Bean
        static BeanNameAutoProxyCreator cglibProxies() {
            return proxies("cglib*", true);
        }

        private static BeanNameAutoProxyCreator proxies(String name, boolean proxyTargetClass) {
            BeanNameAutoProxyCreator creator = new BeanNameAutoProxyCreator();
            creator.setBeanNames(name);
            creator.setInterceptorNames("recorder");
            creator.setProxyTargetClass(proxyTargetClass);
            return creator;
        }
    }

    private AnnotationConfigApplicationContext context;

    private MethodInvoker invoker;

    @BeforeEach
    void setUp() {
        context = new AnnotationConfigApplicationContext(Config.class);
        ClassLoader classLoader = getClass().getClassLoader();
        invoker = new MethodInvoker(new ClassResolver(classLoader), new BeanResolver(context),
                new ScriptEvaluator(context, getClass().getClassLoader()), new ValueConverter(classLoader));
        INTERCEPTED.clear();
    }

    @AfterEach
    void tearDown() {
        context.close();
    }

    private InvocationResult invoke(Class<?> type, String method, String beanName, @Nullable String script) {
        return invoker.invoke(type.getName(), method, beanName, script);
    }

    private @Nullable Object call(String method, @Nullable String script) {
        InvocationResult result = invoke(Service.class, method, "plain", script);
        assertThat(result.thrown()).isNull();
        return result.value();
    }

    private void assertFails(ErrorCode code, String method, @Nullable String script, String message) {
        assertThatExceptionOfType(SidedoorException.class)
                .isThrownBy(() -> invoke(Service.class, method, "plain", script))
                .withMessageContaining(message)
                .satisfies(e -> assertThat(e.code()).isEqualTo(code));
    }

    @Test
    void 引数を宣言の型へ変換して呼び出す() {
        assertThat(invoke(Service.class, "add", "plain", "[1, 2]"))
                .isEqualTo(new InvocationResult(Service.class.getName(), "add(long,java.lang.Long)", 3L, null));
        assertThat(call("dto", "[{id: 1, date: '2026-01-02'}, [{id: 2}], {x: 3}]"))
                .isEqualTo(new Dto(6L, LocalDate.of(2026, 1, 2)));
    }

    @Test
    void 配列とリストは引数の並びになる() {
        assertThat(call("add", "Java.to([1, 2], 'int[]')")).isEqualTo(3L);
        assertThat(call("add", "Java.type('java.util.List').of(1, 2)")).isEqualTo(3L);
        assertThat(call("echo", "[[1, 2]]")).isEqualTo(List.of(1, 2));
        assertThat(call("varargs", "['a', [1, 2, 3]]")).isEqualTo("a3");
    }

    @Test
    void 配列以外は1個の引数になる() {
        assertThat(call("find", "'x'")).isEqualTo("field:x");
        assertThat(call("echo", "null")).isNull();
        assertThat(call("echo", "({a: 1})")).isEqualTo(Map.of("a", 1));
    }

    @Test
    void nullの引数はOptionalなら空になる() {
        assertThat(call("describeOptional", "null")).isEqualTo("empty");
        assertThat(call("describeOptional", "'x'")).isEqualTo("present");
    }

    @Test
    void 引数のスクリプトではproceedを使えない() {
        assertThat(call("echo", "typeof proceed")).isEqualTo("undefined");
    }

    @Test
    void 値がなければ引数なしになる() {
        for (String script : new String[] { null, "", " \n", "undefined", "// コメント", "[]" }) {
            assertThat(call("nothing", script)).isNull();
        }
    }

    @Test
    void 引数の過不足と変換の失敗はARGUMENT_MISMATCHになる() {
        assertFails(ErrorCode.ARGUMENT_MISMATCH, "add", null, "add(long,java.lang.Long)");
        assertFails(ErrorCode.ARGUMENT_MISMATCH, "add", "[1, 2, 3]", "スクリプトの値は 3 個");
        assertFails(ErrorCode.ARGUMENT_MISMATCH, "nothing", "null", "スクリプトの値は 1 個");
        assertFails(ErrorCode.ARGUMENT_MISMATCH, "add", "[1, 'x']", "2 番目の引数");
        assertFails(ErrorCode.ARGUMENT_MISMATCH, "add", "[null, 1]", "1 番目の引数");
        assertFails(ErrorCode.ARGUMENT_MISMATCH, "varargs", "['a', 1, 2]", "スクリプトの値は 3 個");
    }

    @Test
    void スクリプトのエラーはSCRIPT_ERRORになる() {
        assertFails(ErrorCode.SCRIPT_ERROR, "nothing", "foo", "foo is not defined");
        assertFails(ErrorCode.SCRIPT_ERROR, "nothing", "var x = ;", "SyntaxError");
        assertThatExceptionOfType(SidedoorException.class)
                .isThrownBy(() -> invoke(Service.class, "nothing", "plain",
                        "throw new (Java.type('java.io.IOException'))('io')"))
                .withCauseExactlyInstanceOf(IOException.class)
                .satisfies(e -> assertThat(e.code()).isEqualTo(ErrorCode.SCRIPT_ERROR));
    }

    @Test
    void 呼び出したメソッドが投げた例外を結果として返す() {
        assertThat(invoke(Service.class, "throwChecked", "plain", null).thrown())
                .isExactlyInstanceOf(IOException.class).hasMessage("checked").hasRootCauseMessage("cause");
        assertThat(invoke(Service.class, "throwError", "plain", null).thrown())
                .isExactlyInstanceOf(AssertionError.class);
    }

    private InvocationResult start(Object returned) {
        context.getBean(AsyncService.class).returned = returned;
        InvocationResult result = invoke(AsyncService.class, "start", "", null);
        assertThat(result.method()).isEqualTo("start()");
        return result;
    }

    /** 別のスレッドで、少し後に終わる。 */
    private static <T> CompletableFuture<T> later(Supplier<T> supplier) {
        return CompletableFuture.supplyAsync(supplier, CompletableFuture.delayedExecutor(50, TimeUnit.MILLISECONDS));
    }

    private static <T> Future<T> run(Callable<T> callable) {
        FutureTask<T> task = new FutureTask<>(callable);
        Thread.ofVirtual().start(task);
        return task;
    }

    @Test
    void 非同期のメソッドは終わるのを待って値を返す() {
        for (Object returned : List.of(CompletableFuture.completedFuture("x"), later(() -> "x"),
                later(() -> "x").minimalCompletionStage(), run(() -> "x"))) {
            assertThat(start(returned)).isEqualTo(
                    new InvocationResult(AsyncService.class.getName(), "start()", "x", null));
        }
        InvocationResult nothing = start(later(() -> null));
        assertThat(nothing.value()).isNull();
        assertThat(nothing.thrown()).isNull();
    }

    @Test
    void 非同期のメソッドの失敗はもとの例外を返す() {
        IOException failure = new IOException("後で失敗");
        CompletableFuture<Object> late = later(() -> {
            throw new CompletionException(failure);
        });
        for (Object returned : List.of(CompletableFuture.failedFuture(failure), late, late.thenApply(value -> value),
                late.minimalCompletionStage(), run(() -> {
                    throw failure;
                }), run(() -> {
                    throw new ExecutionException(new CompletionException(failure));
                }))) {
            InvocationResult result = start(returned);
            assertThat(result.thrown()).isSameAs(failure);
            assertThat(result.value()).isNull();
        }
        // 原因のないものは、そのまま返す。
        assertThat(start(CompletableFuture.failedFuture(new CompletionException("原因なし", null))).thrown())
                .hasMessage("原因なし");
    }

    @Test
    void 取り消された非同期のメソッドはCancellationExceptionになる() {
        CompletableFuture<Object> cancelled = new CompletableFuture<>();
        cancelled.cancel(false);
        FutureTask<Object> task = new FutureTask<>(() -> "x");
        task.cancel(false);
        for (Object returned : List.of(cancelled, cancelled.thenApply(value -> value),
                cancelled.minimalCompletionStage(), task)) {
            assertThat(start(returned).thrown()).isInstanceOf(CancellationException.class);
        }
    }

    @Test
    void 非同期のメソッドが終わらなければ取り消さずに打ち切る() {
        ClassLoader classLoader = getClass().getClassLoader();
        invoker = new MethodInvoker(new ClassResolver(classLoader), new BeanResolver(context),
                new ScriptEvaluator(context, classLoader), new ValueConverter(classLoader), Duration.ofSeconds(1));
        for (Future<?> returned : List.of(new CompletableFuture<>(), new FutureTask<>(() -> "x"))) {
            assertThat(start(returned).thrown()).isExactlyInstanceOf(TimeoutException.class)
                    .hasMessage("1秒待っても終わりませんでした");
            assertThat(returned.isDone()).isFalse();
        }
    }

    @Test
    void 非同期のメソッドを待つ間の割り込みはスレッドに残す() {
        Thread.currentThread().interrupt();
        InvocationResult result = start(new CompletableFuture<>());
        assertThat(Thread.interrupted()).isTrue();
        assertThat(result.thrown()).isInstanceOf(InterruptedException.class);
    }

    @Test
    void クラスの初期化の失敗も結果として返す() {
        assertThat(invoke(BrokenClass.class, "run", "", null).thrown())
                .isExactlyInstanceOf(ExceptionInInitializerError.class);
        // 2回目からは NoClassDefFoundError になる。
        assertThat(invoke(BrokenClass.class, "run", "", null).thrown())
                .isExactlyInstanceOf(NoClassDefFoundError.class);
    }

    @ParameterizedTest
    @ValueSource(strings = { "plainHandler", "cglibHandler", "jdkHandler" })
    void 総称型の親を指定しても型変数をBeanのクラスで解決する(String beanName) {
        assertThat(invoke(Handler.class, "handle", beanName, "({id: 1})").value()).isEqualTo("dto1");
        assertThat(invoke(Handler.class, "handleAll", beanName, "[[{id: 1}]]").value()).isEqualTo("all:[dto1]");
        assertThat(invoke(DtoHandler.class, "handleAll", beanName, "[[{id: 1}]]").value()).isEqualTo("all:[dto1]");
    }

    @Test
    void 型変数をプロキシのインタフェースで解決する() {
        for (Class<?> type : List.of(Handler.class, DtoHandlerRepository.class)) {
            assertThat(invoke(type, "handle", "repositoryHandler", "({id: 1})").value()).isEqualTo("Dto");
            assertThat(invoke(type, "handleAll", "repositoryHandler", "[[{id: 1}]]").value()).isEqualTo("all:[Dto]");
        }
    }

    @Test
    void 可視性によらず呼び出せる() {
        for (String method : List.of("privateMethod", "packagePrivateMethod", "protectedMethod", "finalMethod")) {
            for (String beanName : List.of("plain", "cglib", "jdk")) {
                assertThat(invoke(Service.class, method, beanName, null).value()).as(method + " " + beanName)
                        .isEqualTo("field");
            }
        }
        assertThat(INTERCEPTED).containsExactly("packagePrivateMethod", "protectedMethod");
    }

    @Test
    void 静的メソッドはBeanがなくても呼び出せる() {
        assertThat(invoke(Service.class, "staticMethod", "", "1").value()).isEqualTo("static1");
        assertThat(invoke(SubService.class, "staticMethod", "", "1").value()).isEqualTo("static1");
    }

    @Test
    void CGLIBプロキシではアスペクトが効く() {
        assertThat(AopUtils.isCglibProxy(context.getBean("cglib"))).isTrue();
        assertThat(invoke(Service.class, "find", "cglib", "'x'").value()).isEqualTo("field:x");
        assertThat(invoke(Repository.class, "find", "cglib", "'x'").value()).isEqualTo("field:x");
        assertThat(invoke(Service.class, "describe", "cglib", "'x'").value()).isEqualTo("default:x");
        assertThat(INTERCEPTED).containsExactly("find", "find", "describe");
    }

    @Test
    void JDKプロキシではアスペクトが効く() {
        assertThat(AopUtils.isJdkDynamicProxy(context.getBean("jdk"))).isTrue();
        assertThat(invoke(Service.class, "find", "jdk", "'x'").value()).isEqualTo("field:x");
        assertThat(invoke(Repository.class, "find", "jdk", "'x'").value()).isEqualTo("field:x");
        assertThat(invoke(Service.class, "describe", "jdk", "'x'").value()).isEqualTo("default:x");
        assertThat(INTERCEPTED).containsExactly("find", "find", "describe");
    }

    @ParameterizedTest
    @CsvSource({ "plainEcho, 0", "cglibEcho, 1", "jdkEcho, 1" })
    void 継承した総称型のメソッドを総称型でないインタフェースで公開しても呼び出せる(String beanName, int intercepted) {
        for (String method : List.of("echo", "echo(Object)", "echo(Long)")) {
            INTERCEPTED.clear();
            assertThat(invoke(ExposedEcho.class, method, beanName, "1")).isEqualTo(
                    new InvocationResult(ExposedEcho.class.getName(), "echo(java.lang.Object)", "Long:1", null));
            assertThat(INTERCEPTED).hasSize(intercepted);
        }
    }

    @ParameterizedTest
    @CsvSource({ "plainPrimitive, 0, 0", "cglibPrimitive, 1, 1", "jdkPrimitive, 1, 0" })
    void 引数がlongとLongのように違うだけのメソッドを呼び分ける(String beanName, int boxed, int primitive) {
        for (String method : List.of("echo(Object)", "echo(Long)")) {
            INTERCEPTED.clear();
            assertThat(invoke(PrimitiveEcho.class, method, beanName, "1")).isEqualTo(
                    new InvocationResult(PrimitiveEcho.class.getName(), "echo(java.lang.Object)", "Long:1", null));
            assertThat(INTERCEPTED).hasSize(boxed);
        }
        INTERCEPTED.clear();
        assertThat(invoke(PrimitiveEcho.class, "echo(long)", beanName, "1").value()).isEqualTo("long:1");
        // JDK プロキシのインタフェースにない echo(long) は、実体に対して呼ぶ。
        assertThat(INTERCEPTED).hasSize(primitive);
    }

    @ParameterizedTest
    @ValueSource(strings = { "plainDescribed", "cglibDescribed", "jdkDescribed" })
    void 別のパッケージの親の公開していないメソッドは実体に対して呼ぶ(String beanName) {
        assertThat(invoke(PackagePrivateParent.class, "describe", beanName, "'x'").value()).isEqualTo("parent:x");
        assertThat(INTERCEPTED).isEmpty();
        // Java のコードから見えるのはインタフェースのメソッドだが、JVM は親のメソッドを選ぶので、呼び出せない。
        assertThat(invoke(DescribedChild.class, "describe", beanName, "'x'").thrown())
                .isInstanceOf(IllegalAccessError.class);
    }

    @Test
    void 親の公開していないメソッドでもサブクラスで公開していればアスペクトが効く() {
        assertThat(invoke(NarrowParent.class, "find", "cglibWidened", "1").value()).isEqualTo("widening:1");
        assertThat(INTERCEPTED).containsExactly("find");
    }

    @Test
    void finalのメソッドもインタフェースを通せばアスペクトが効く() {
        assertThat(invoke(DefaultEcho.class, "echo", "cglibFinal", "1").value()).isEqualTo("final:1");
        assertThat(INTERCEPTED).containsExactly("echo");
    }

    @Test
    void JDKプロキシのインタフェースにないメソッドは実体に対して呼ぶ() {
        assertThat(invoke(Service.class, "add", "jdk", "[1, 2]").value()).isEqualTo(3L);
        assertThat(INTERCEPTED).isEmpty();
    }

    @Test
    void 継承したメソッドを呼び出せる() {
        assertThat(invoke(SubService.class, "find", "", "'x'"))
                .isEqualTo(new InvocationResult(SubService.class.getName(), "find(java.lang.String)", "field:x", null));
    }
}
