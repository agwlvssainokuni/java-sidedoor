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
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.io.IOException;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Supplier;
import java.util.stream.Stream;

import org.aspectj.lang.ProceedingJoinPoint;
import org.aspectj.lang.annotation.Around;
import org.aspectj.lang.annotation.Aspect;
import org.aspectj.lang.reflect.MethodSignature;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedClass;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.aop.framework.ProxyFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.EnableAspectJAutoProxy;

import cherry.sidedoor.record.CallRecord;
import cherry.sidedoor.record.CallRecorder;
import cherry.sidedoor.record.CallRecorder.Binding;
import cherry.sidedoor.record.CallTarget;
import cherry.sidedoor.record.RequestRecord;
import cherry.sidedoor.record.RequestRecording;
import cherry.sidedoor.record.TestCalls;
import cherry.sidedoor.resolve.ClassResolver;
import cherry.sidedoor.script.ScriptEvaluator;
import cherry.sidedoor.script.ValueConverter;
import cherry.sidedoor.stub.InterceptedCallRecordTest.CglibConfig;
import cherry.sidedoor.stub.InterceptedCallRecordTest.JdkConfig;
import cherry.sidedoor.value.ThrownException;
import cherry.sidedoor.value.ValueSummary;

/** 横取り点を通った呼出しの記録。CGLIB プロキシと JDK プロキシの両方で確かめる。 */
@ParameterizedClass(name = "{0}")
@ValueSource(classes = { CglibConfig.class, JdkConfig.class })
public class InterceptedCallRecordTest {

    public record User(Long id, String name) {
    }

    interface Repository<T, K> {

        Optional<T> findById(K key);

        T save(T entity);

        List<T> findAll();
    }

    interface UserRepository extends Repository<User, Long> {

        default int size() {
            return findAll().size();
        }
    }

    /** Spring Data の実装クラスのように、総称型のまま動くもの。 */
    static class SimpleRepository<T, K> implements Repository<T, K> {

        @Override
        public Optional<T> findById(K key) {
            return Optional.empty();
        }

        @Override
        public T save(T entity) {
            return entity;
        }

        @Override
        public List<T> findAll() {
            return List.of();
        }
    }

    interface Users {

        User register(String name);

        void nothing(int n);

        Object echo(@Nullable Object value);

        void fail(Throwable e) throws IOException;

        String failInside(Throwable e) throws IOException;

        /** 自身のプロキシを通して再帰する。 */
        int depth(int n);

        default String described() {
            return "described";
        }
    }

    interface Inherited<T> {

        T inherited(T value);
    }

    abstract static class Base<T> implements Inherited<T> {

        @Override
        public T inherited(T value) {
            return value;
        }

        public T concrete(T value) {
            return value;
        }
    }

    /** {@link Base#concrete} を、総称型でない引数型で公開する。 */
    interface Concrete {

        User concrete(User value);
    }

    static class UserService extends Base<User> implements Users, Concrete {

        private final UserRepository users;

        private final ObjectProvider<Users> self;

        UserService(UserRepository users, ObjectProvider<Users> self) {
            this.users = users;
            this.self = self;
        }

        @Override
        public User register(String name) {
            users.findById(1L);
            return users.save(new User(1L, name));
        }

        @Override
        public void nothing(int n) {
        }

        @Override
        public Object echo(@Nullable Object value) {
            return value;
        }

        @Override
        public void fail(Throwable e) throws IOException {
            switch (e) {
                case IOException checked -> throw checked;
                case RuntimeException unchecked -> throw unchecked;
                case Error error -> throw error;
                default -> throw new IllegalArgumentException(e);
            }
        }

        @Override
        public String failInside(Throwable e) throws IOException {
            self.getObject().fail(e);
            return "";
        }

        @Override
        public int depth(int n) {
            return n == 0 ? 0 : self.getObject().depth(n - 1) + 1;
        }
    }

    @Aspect
    static class StubAspect {

        @Autowired
        private StubInterception stubs;

        @Around("execution(* cherry.sidedoor.stub.InterceptedCallRecordTest.*.*(..))"
                + " && !within(cherry.sidedoor.stub.InterceptedCallRecordTest.*Config)"
                + " || execution(* java.util.function.Supplier.get()) && bean(lambda)")
        Object around(ProceedingJoinPoint pjp) throws Throwable {
            return stubs.around(pjp);
        }
    }

    abstract static class BaseConfig {

        /** Spring Data のリポジトリのように、実装クラスを隠した JDK プロキシであるもの。 */
        @Bean
        UserRepository users() {
            ProxyFactory factory = new ProxyFactory(new SimpleRepository<User, Long>());
            factory.setInterfaces(UserRepository.class);
            factory.addAdvice((org.aopalliance.intercept.MethodInterceptor) invocation ->
                    invocation.getMethod().isDefault() ? 0 : invocation.proceed());
            return (UserRepository) factory.getProxy();
        }

        /** MyBatis の Mapper のように、実装クラスのないもの。 */
        @Bean
        Mapper mapper() {
            return (Mapper) Proxy.newProxyInstance(getClass().getClassLoader(), new Class<?>[] { Mapper.class },
                    (proxy, method, args) -> 1);
        }

        @Bean
        Supplier<String> lambda() {
            return () -> "lambda";
        }

        @Bean
        UserService userService(UserRepository users, ObjectProvider<Users> self) {
            return new UserService(users, self);
        }

        @Bean
        StubAspect stubAspect() {
            return new StubAspect();
        }

        @Bean
        CallRecorder recorder() {
            return new CallRecorder();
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
        StubInterception stubInterception(StubRegistry registry, ScriptEvaluator evaluator, CallRecorder recorder) {
            return new StubInterception(registry, evaluator, new ValueConverter(getClass().getClassLoader()),
                    recorder);
        }
    }

    interface Mapper {

        int insert(String name);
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

    private CallRecorder recorder;

    private Users service;

    public InterceptedCallRecordTest(Class<?> config) {
        this.config = config;
    }

    @BeforeEach
    void setUp() {
        context = new AnnotationConfigApplicationContext(config);
        registry = context.getBean(StubRegistry.class);
        recorder = context.getBean(CallRecorder.class);
        service = context.getBean(Users.class);
    }

    @AfterEach
    void tearDown() {
        context.close();
    }

    private interface Action {

        void run() throws Exception;
    }

    /** 記録せずに行う。例外は捨てる。 */
    private static void ignoreFailure(Action action) {
        try {
            action.run();
        } catch (Exception e) {
            // 回数で確かめる。
        }
    }

    /** 1つのリクエストの処理として行い、記録した呼出しを返す。例外は捨てる。 */
    private List<CallRecord> record(Action action) {
        RequestRecording recording = recorder.start("GET /");
        try (Binding _ = recorder.bind(recording)) {
            action.run();
        } catch (Exception e) {
            // 記録で確かめる。
        }
        recorder.finish(recording, 200);
        List<RequestRecord> records = recorder.records();
        recorder.clear();
        return records.isEmpty() ? List.of() : records.getFirst().calls();
    }

    private static String describe(CallRecord call) {
        String className = call.target().className();
        ValueSummary result = call.result();
        return "%d %s#%s%s => %s".formatted(call.depth(), className.substring(className.indexOf('$') + 1),
                call.target().method(), call.arguments(),
                call.exception() != null ? call.exception().type() : result == null ? "void" : result.text());
    }

    @Test
    void 呼び出した順に入れ子の深さと引数と結果を残す() {
        List<CallRecord> calls = record(() -> service.register("bob"));
        assertThat(calls).extracting(InterceptedCallRecordTest::describe).containsExactly(
                "0 UserService#register(java.lang.String)[\"bob\"] => User{id=1, name=\"bob\"}",
                "1 UserRepository#findById(java.lang.Object)[1] => Optional.empty",
                "1 UserRepository#save(java.lang.Object)[User{id=1, name=\"bob\"}] => User{id=1, name=\"bob\"}");
        assertThat(calls).extracting(CallRecord::index).containsExactly(0, 1, 2);
        assertThat(calls).extracting(CallRecord::finishOrder).containsExactly(2, 0, 1);
        assertThat(calls).extracting(CallRecord::stubbed).containsOnly(false);
    }

    /** 値は後で変わりうるので、呼び出したその場で要約する。 */
    @Test
    void 引数は呼び出した時点の値で残す() {
        List<Object> value = new ArrayList<>(List.of(1));
        registry.register(UserService.class.getName(), "echo", "arg0.add(2); proceed()");
        CallRecord call = record(() -> service.echo(value)).getFirst();
        assertThat(call.arguments()).containsExactly("[1]");
        assertThat(call.result().text()).isEqualTo("[1, 2]");
    }

    @Test
    void 戻り値のないメソッドでは結果を残さない() {
        assertThat(record(() -> service.nothing(1))).singleElement()
                .satisfies(call -> assertThat(call.result()).isNull())
                .satisfies(call -> assertThat(call.exception()).isNull());
        // null を返したのとは区別する。
        assertThat(record(() -> service.echo(null)).getFirst().result()).isEqualTo(new ValueSummary("null", true));
    }

    @Test
    void 例外は記録し同じものを呼出し元へ投げる() {
        for (Throwable e : List.of(new IOException("checked"), new IllegalStateException("unchecked"),
                new AssertionError("error"))) {
            List<CallRecord> calls = record(() -> assertThatExceptionOfType(e.getClass())
                    .isThrownBy(() -> service.failInside(e)).isSameAs(e));
            assertThat(calls).hasSize(2).allSatisfy(call -> {
                assertThat(call.exception())
                        .isEqualTo(new ThrownException(e.getClass().getName(), e.getMessage()));
                assertThat(call.result()).isNull();
            });
        }
    }

    @Test
    void スタブが動いた呼出しも残す() {
        registry.register(UserRepository.class.getName(), "save", "({id: 99, name: arg0.name()})");
        List<CallRecord> calls = record(() -> assertThat(service.register("bob").id()).isEqualTo(99));
        assertThat(calls).extracting(CallRecord::stubbed).containsExactly(false, false, true);
        assertThat(calls.getLast().result().text()).isEqualTo("User{id=99, name=\"bob\"}");
    }

    @Test
    void スタブから呼んだ元の処理の中の呼出しは入れ子になる() {
        registry.register(UserService.class.getName(), "register", "proceed(); proceed(); null");
        List<CallRecord> calls = record(() -> service.register("bob"));
        assertThat(calls).extracting(CallRecord::depth).containsExactly(0, 1, 1, 1, 1);
        assertThat(calls).extracting(CallRecord::stubbed).containsExactly(true, false, false, false, false);
        assertThat(calls.getFirst().result().text()).isEqualTo("null");

        registry.register(UserService.class.getName(), "register", "foo");
        assertThat(record(() -> service.register("bob"))).singleElement().satisfies(call -> {
            assertThat(call.stubbed()).isTrue();
            assertThat(call.exception().type()).isEqualTo(StubExecutionException.class.getName());
        });
    }

    private static final String NEW_EXCEPTION = "new (Java.type('java.lang.IllegalStateException'))('x')";

    /** スクリプトと、結果を差し替えたか。元の処理は {@code new User(1, "bob")} を返す。 */
    static Stream<Arguments> 値を返すスクリプト() {
        return Stream.of(
                Arguments.of("proceed()", false),
                Arguments.of("const user = proceed(); arg0.length; user", false),
                Arguments.of("proceed(); proceed()", false),
                Arguments.of("arg0 === 'bob' ? proceed() : null", false),
                Arguments.of("null", true),
                Arguments.of("proceed(); null", true),
                Arguments.of("({id: 1, name: 'bob'})", true),
                // 中身が同じでも、作り直したものは差し替えである。
                Arguments.of("const user = proceed(); ({id: user.id(), name: user.name()})", true),
                Arguments.of("proceed(); throw " + NEW_EXCEPTION, true),
                // スクリプトと変換の誤り。
                Arguments.of("proceed(); missing", true),
                Arguments.of("proceed(); 5", true),
                Arguments.of("proceed(1)", true));
    }

    @ParameterizedTest
    @MethodSource("値を返すスクリプト")
    void 元の処理の値をそのまま返したときだけ差し替えていないとする(String script, boolean replaced) {
        Stub stub = registry.register(UserService.class.getName(), "register", script);
        CallRecord call = record(() -> service.register("bob")).getFirst();
        assertThat(call.stubbed()).isTrue();
        assertThat(call.replaced()).isEqualTo(replaced);
        assertThat(stub.replaced() + stub.failed()).as("記録しているとき").isEqualTo(replaced ? 1 : 0);
        ignoreFailure(() -> service.register("bob"));
        assertThat(stub.runs()).isEqualTo(2);
        assertThat(stub.replaced() + stub.failed()).as("記録していないとき").isEqualTo(replaced ? 2 : 0);
    }

    static Stream<Arguments> 値を返さないスクリプト() {
        return Stream.of(
                Arguments.of("proceed()", false),
                // 更新だけを取り消すスタブの形。
                Arguments.of("const result = proceed(); arg0 + 1; result", false),
                Arguments.of("proceed(); proceed(); 1", false),
                Arguments.of("undefined", true),
                Arguments.of("arg0 === 2 ? proceed() : 1", true),
                Arguments.of("proceed(); throw " + NEW_EXCEPTION, true),
                Arguments.of("proceed(); missing", true));
    }

    @ParameterizedTest
    @MethodSource("値を返さないスクリプト")
    void 戻り値のないメソッドでは元の処理を行って正常に終わったときだけ差し替えていないとする(String script, boolean replaced) {
        Stub stub = registry.register(UserService.class.getName(), "nothing", script);
        assertThat(record(() -> service.nothing(1))).singleElement().satisfies(call -> {
            assertThat(call.stubbed()).isTrue();
            assertThat(call.replaced()).isEqualTo(replaced);
        });
        assertThat(stub.replaced() + stub.failed()).as("記録しているとき").isEqualTo(replaced ? 1 : 0);
        ignoreFailure(() -> service.nothing(1));
        assertThat(stub.runs()).isEqualTo(2);
        assertThat(stub.replaced() + stub.failed()).as("記録していないとき").isEqualTo(replaced ? 2 : 0);
    }

    static Stream<Arguments> 例外を受け取るスクリプト() {
        return Stream.of(
                Arguments.of("proceed()", false),
                Arguments.of("try { proceed() } catch (e) { throw e }", false),
                Arguments.of("Java.type('java.util.List').of(1).forEach(x => proceed())", false),
                Arguments.of("let first; try { proceed() } catch (e) { first = e };"
                        + " try { proceed() } catch (e) { throw first }", false),
                Arguments.of("try { proceed() } catch (e) { throw " + NEW_EXCEPTION + " }", true),
                Arguments.of("try { proceed() } catch (e) { throw e.getCause() }", true),
                Arguments.of("try { proceed() } catch (e) { 'x' }", true),
                Arguments.of("try { proceed() } catch (e) { missing }", true),
                Arguments.of("throw " + NEW_EXCEPTION, true));
    }

    @ParameterizedTest
    @MethodSource("例外を受け取るスクリプト")
    void 元の処理の例外をそのまま伝えたときだけ差し替えていないとする(String script, boolean replaced) {
        for (String method : List.of("fail", "failInside")) {
            registry.clear(null);
            Stub stub = registry.register(UserService.class.getName(), method, script);
            long expected = 0;
            // 最後のものは、呼び出すたびに、別の例外に包まれて投げられる。
            for (Exception e : List.of(new IOException("checked", new IOException("原因")),
                    new IllegalStateException("x", new IllegalStateException("x")), new Exception("x"))) {
                List<CallRecord> calls = record(() -> {
                    if (method.equals("fail")) {
                        service.fail(e);
                    } else {
                        service.failInside(e);
                    }
                });
                assertThat(calls.getFirst().stubbed()).isTrue();
                assertThat(calls.getFirst().replaced()).as("%s %s", method, e).isEqualTo(replaced);
                // 記録していないときも、同じ判定で数える。
                try {
                    if (method.equals("fail")) {
                        service.fail(e);
                    } else {
                        service.failInside(e);
                    }
                } catch (Exception ignored) {
                    // 回数で確かめる。
                }
                expected += replaced ? 2 : 0;
                assertThat(stub.replaced() + stub.failed()).as("%s %s", method, e).isEqualTo(expected);
            }
        }
    }

    @Test
    void 内側で差し替えても外側はその結果をそのまま返せば差し替えていないとする() {
        registry.register(UserService.class.getName(), "register", "proceed()");
        registry.register(UserRepository.class.getName(), "save", "({id: 99, name: arg0.name()})");
        List<CallRecord> calls = record(() -> assertThat(service.register("bob").id()).isEqualTo(99));
        assertThat(calls).extracting(CallRecord::stubbed).containsExactly(true, false, true);
        assertThat(calls).extracting(CallRecord::replaced).containsExactly(false, false, true);

        // 内側のスタブの失敗も、外側からは元の処理の例外に見える。
        registry.register(UserRepository.class.getName(), "save", "missing");
        calls = record(() -> service.register("bob"));
        assertThat(calls).extracting(call -> call.exception() == null).containsExactly(false, true, false);
        assertThat(calls).extracting(CallRecord::replaced).containsExactly(false, false, true);
    }

    @Test
    void 記録の対象のリクエストの外では記録しない() {
        recorder.setEnabled(true);
        assertThat(service.register("bob").name()).isEqualTo("bob");
        assertThat(recorder.records()).isEmpty();
    }

    private interface Operation {

        @Nullable Object call(AnnotationConfigApplicationContext context);
    }

    static Stream<Arguments> 呼び出し方() {
        return Stream.of(
                operation("クラスのメソッド", UserService.class, "echo(java.lang.Object)", "null",
                        context -> context.getBean(Users.class).echo("x")),
                operation("総称型の親から継承したメソッド", UserService.class, "inherited(java.lang.Object)", "null",
                        context -> inherited(context).inherited(new User(1L, "a"))),
                operation("継承したメソッドを総称型でないインタフェースで呼び出したとき", UserService.class,
                        "concrete(java.lang.Object)", "null", context -> context.getBean(Concrete.class).concrete(new User(1L, "a"))),
                operation("インタフェースにだけ宣言のあるメソッド", UserService.class, "described()", "null",
                        context -> context.getBean(Users.class).described()),
                operation("リポジトリの継承したメソッド", UserRepository.class, "findById(java.lang.Object)", "null",
                        context -> context.getBean(UserRepository.class).findById(1L)),
                operation("リポジトリを親の型で呼び出したとき", UserRepository.class, "save(java.lang.Object)", "null",
                        context -> parent(context).save(new User(1L, "a"))),
                operation("リポジトリの default メソッド", UserRepository.class, "size()", "5",
                        context -> context.getBean(UserRepository.class).size()),
                operation("実装クラスのない Mapper", Mapper.class, "insert(java.lang.String)", "5",
                        context -> context.getBean(Mapper.class).insert("a")),
                operation("ラムダ式", Supplier.class, "get()", "'stub'",
                        context -> context.getBean(Supplier.class).get()));
    }

    @SuppressWarnings("unchecked")
    private static Inherited<User> inherited(AnnotationConfigApplicationContext context) {
        return context.getBean("userService", Inherited.class);
    }

    @SuppressWarnings("unchecked")
    private static Repository<User, Long> parent(AnnotationConfigApplicationContext context) {
        return context.getBean("users", Repository.class);
    }

    private static Arguments operation(String name, Class<?> type, String method, String script,
            Operation operation) {
        return Arguments.argumentSet(name, new CallTarget(type.getName(), method), script, operation);
    }

    @ParameterizedTest
    @MethodSource("呼び出し方")
    void 記録した名前でスタブを登録すればその呼出しに効く(CallTarget expected, String script,
            Operation operation) {
        CallRecord before = record(() -> operation.call(context)).getFirst();
        assertThat(before.target()).isEqualTo(expected);
        assertThat(before.stubbed()).isFalse();

        Stub stub = registry.register(before.target().className(), before.target().method(), script);
        assertThat(new CallTarget(stub.className(), stub.notation())).isEqualTo(expected);
        assertThat(record(() -> operation.call(context)).getFirst())
                .satisfies(after -> assertThat(after.stubbed()).isTrue())
                .satisfies(after -> assertThat(after.target()).isEqualTo(expected));
    }

    public static class BrokenException extends RuntimeException {

        private static final long serialVersionUID = 1L;

        @Override
        public String getMessage() {
            throw new IllegalStateException("getMessage");
        }
    }

    @Test
    void 値や例外を調べられなくても元の処理は続く() {
        List<Object> list = new ArrayList<>(List.of(1, 2));
        List<Object> broken = list.subList(0, 1);
        list.add(3);
        List<CallRecord> calls = record(() -> assertThat(service.echo(broken)).isSameAs(broken));
        assertThat(calls.getFirst().result().text()).contains("ConcurrentModificationException");

        BrokenException e = new BrokenException();
        calls = record(() -> assertThatExceptionOfType(BrokenException.class).isThrownBy(() -> service.fail(e))
                .isSameAs(e));
        assertThat(calls.getFirst().exception().type()).isEqualTo(BrokenException.class.getName());
        assertThat(calls.getFirst().exception().message()).contains("IllegalStateException");
    }

    /** 記録の処理が途中で失敗するように、横取り点の部品のほうを壊す。 */
    @Test
    void 呼出しを調べられなければ記録しないだけで元の処理は続く() throws Throwable {
        ProceedingJoinPoint pjp = mock(ProceedingJoinPoint.class);
        MethodSignature signature = mock(MethodSignature.class);
        when(signature.getMethod()).thenThrow(new NoClassDefFoundError("missing"));
        when(pjp.getSignature()).thenReturn(signature);
        when(pjp.proceed()).thenReturn("original");
        StubInterception interception = context.getBean(StubInterception.class);
        assertThat(record(() -> assertThat(assertDoesNotThrow(() -> interception.around(pjp)))
                .isEqualTo("original"))).isEmpty();
    }

    private interface ThrowingSupplier {

        Object get() throws Throwable;
    }

    private static Object assertDoesNotThrow(ThrowingSupplier supplier) {
        try {
            return supplier.get();
        } catch (Throwable e) {
            throw new AssertionError("例外が投げられました", e);
        }
    }

    /** 記録の処理の途中でスタックが尽きることもある。 */
    @Test
    void スタックが尽きても元の処理の例外が届きその後も記録できる() {
        List<CallRecord> calls = record(() -> assertThatExceptionOfType(StackOverflowError.class)
                .isThrownBy(() -> service.depth(Integer.MAX_VALUE)));
        assertThat(calls).hasSizeGreaterThan(100);
        assertThat(calls.getFirst().exception().type()).isEqualTo("java.lang.StackOverflowError");
        assertThat(record(() -> service.register("bob"))).extracting(CallRecord::depth).containsExactly(0, 1, 1);
    }

    /** core のテストのクラスパスには {@code spring-tx} がない。あるときの振る舞いは {@code integration} で確かめる。 */
    @Test
    void トランザクションの部品がなくても記録できる() {
        assertThat(getClass().getClassLoader().getResource("org/springframework/transaction/support/"
                + "TransactionSynchronizationManager.class")).isNull();
        assertThat(record(() -> service.register("bob"))).hasSize(3)
                .allSatisfy(call -> assertThat(call.transaction()).isEqualTo(TestCalls.NO_TRANSACTION));
    }

    @Test
    void 多くの要素を持つ値も短く残す() {
        CallRecord call = record(() -> service.echo(Map.of("a", "x".repeat(10_000_000)))).getFirst();
        assertThat(call.arguments().getFirst()).hasSizeLessThan(200).contains("(全10000000文字)");
    }
}
