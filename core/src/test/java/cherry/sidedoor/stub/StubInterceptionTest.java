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
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;

import java.io.IOException;
import java.lang.reflect.Proxy;
import java.lang.reflect.UndeclaredThrowableException;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import org.aspectj.lang.ProceedingJoinPoint;
import org.aspectj.lang.annotation.Around;
import org.aspectj.lang.annotation.Aspect;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import org.slf4j.LoggerFactory;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.ParameterizedClass;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.aop.framework.ProxyFactory;
import org.springframework.aop.support.AopUtils;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.EnableAspectJAutoProxy;

import cherry.sidedoor.resolve.ClassResolver;
import cherry.sidedoor.resolve.sub.PackagePrivateParent;
import cherry.sidedoor.script.ScriptEvaluator;
import cherry.sidedoor.script.ValueConversionException;
import cherry.sidedoor.script.ValueConverter;
import cherry.sidedoor.stub.StubInterceptionTest.CglibConfig;
import cherry.sidedoor.stub.StubInterceptionTest.JdkConfig;

/** CGLIB プロキシと JDK プロキシの両方で、同じ振る舞いを確かめる。 */
@ParameterizedClass(name = "{0}")
@ValueSource(classes = { CglibConfig.class, JdkConfig.class })
public class StubInterceptionTest {

    public record Dto(Long id) {
    }

    interface Finder<T> {

        T find(T key);

        List<T> findAll();
    }

    interface Calculator {

        long add(long a, long b);

        int primitive();

        BigDecimal decimal(BigDecimal a);

        void nothing();

        void throwing() throws IOException;

        void undeclared();

        List<Dto> dtos();

        CompletableFuture<Dto> later();

        default String defaultMethod() {
            return "original";
        }
    }

    private static final CompletableFuture<Dto> LATER = new CompletableFuture<>();

    abstract static class Base<T> implements Finder<T> {

        @Override
        public List<T> findAll() {
            return List.of();
        }
    }

    static class Service extends Base<Dto> implements Calculator {

        @Override
        public Dto find(Dto key) {
            return key;
        }

        @Override
        public long add(long a, long b) {
            return a + b;
        }

        @Override
        public int primitive() {
            return 1;
        }

        @Override
        public BigDecimal decimal(BigDecimal a) {
            return a;
        }

        @Override
        public void nothing() {
        }

        @Override
        public void throwing() throws IOException {
        }

        @Override
        public void undeclared() {
        }

        @Override
        public List<Dto> dtos() {
            return List.of();
        }

        @Override
        public CompletableFuture<Dto> later() {
            return LATER;
        }
    }

    static class SubService extends Service {
    }

    static class NumberBase<T> {

        public String number(T value) {
            return "Integer";
        }
    }

    interface Numbers {

        String number(int value);

        String number(Integer value);
    }

    /** {@code number(Integer)} は継承し、{@code number(int)} は宣言する。 */
    static class NumberService extends NumberBase<Integer> implements Numbers {

        @Override
        public String number(int value) {
            return "int";
        }
    }

    interface Described {

        default String describe(String value) {
            return "default:" + value;
        }
    }

    /** 別のパッケージの親が、同じ名前と引数の、公開していないメソッドを持つ。 */
    static class DescribedChild extends PackagePrivateParent implements Described {
    }

    @Aspect
    static class StubAspect {

        @Autowired
        private StubInterception stubs;

        @Around("execution(* cherry.sidedoor.stub.StubInterceptionTest.*.*(..))"
                + " && !within(cherry.sidedoor.stub.StubInterceptionTest.*Config)")
        Object around(ProceedingJoinPoint pjp) throws Throwable {
            return stubs.around(pjp);
        }
    }

    abstract static class BaseConfig {

        @Bean
        Service service() {
            return new Service();
        }

        @Bean
        SubService subService() {
            return new SubService();
        }

        @Bean
        NumberService numberService() {
            return new NumberService();
        }

        @Bean
        DescribedChild described() {
            return new DescribedChild();
        }

        /** Spring Data のリポジトリのように、Bean 自体が JDK プロキシであるもの。 */
        @Bean
        DtoFinder dtoFinder() {
            return (DtoFinder) Proxy.newProxyInstance(getClass().getClassLoader(), new Class<?>[] { DtoFinder.class },
                    (proxy, method, args) -> method.getName().equals("findAll") ? List.of() : null);
        }

        /** Spring Data のリポジトリのように、型変数がプロキシのインタフェースでだけ決まるもの。 */
        @Bean
        Object repository() {
            ProxyFactory factory = new ProxyFactory(new GenericFinder<Dto>());
            factory.setInterfaces(DtoFinder.class);
            return factory.getProxy();
        }

        @Bean
        StubAspect stubAspect() {
            return new StubAspect();
        }

        @Bean
        StubInterception stubInterception(AnnotationConfigApplicationContext context) {
            ScriptEvaluator evaluator = new ScriptEvaluator(context, getClass().getClassLoader());
            return new StubInterception(registry(context), evaluator, new ValueConverter(context.getClassLoader()));
        }

        @Bean
        StubRegistry registry(AnnotationConfigApplicationContext context) {
            return new StubRegistry(new ClassResolver(context.getClassLoader()), new ScriptEvaluator(context, getClass().getClassLoader()));
        }
    }

    interface DtoFinder extends Finder<Dto> {
    }

    static class GenericFinder<T> extends Base<T> {

        @Override
        public T find(T key) {
            return key;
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

    private Calculator calculator;

    private Finder<Dto> finder;

    public StubInterceptionTest(Class<?> config) {
        this.config = config;
    }

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUp() {
        context = new AnnotationConfigApplicationContext(config);
        registry = context.getBean(StubRegistry.class);
        calculator = (Calculator) context.getBean("service");
        finder = (Finder<Dto>) context.getBean("service");
        assertThat(AopUtils.isJdkDynamicProxy(calculator)).isEqualTo(config == JdkConfig.class);
    }

    @AfterEach
    void tearDown() {
        context.close();
    }

    private Stub register(Class<?> type, String method, String script) {
        return registry.register(type.getName(), method, script);
    }

    @Test
    void 登録の有無で戻り値が変わる() {
        assertThat(calculator.add(1, 2)).isEqualTo(3);
        register(Service.class, "add", "9999");
        assertThat(calculator.add(1, 2)).isEqualTo(9999);
        assertThat(calculator.primitive()).isEqualTo(1);
        register(Service.class, "add(long,long)", "8888");
        assertThat(calculator.add(1, 2)).isEqualTo(8888);
        assertThat(registry.remove(Service.class.getName(), "add")).isTrue();
        assertThat(calculator.add(1, 2)).isEqualTo(3);
    }

    /** 登録したスタブが効いているかを、利用者が確かめるための回数。 */
    @Test
    void 動いた回数を数え登録し直すと数え直す() {
        Stub add = register(Service.class, "add", "arg0 < 0 ? foo.bar : proceed()");
        Stub other = register(SubService.class, "add", "1");
        assertThat(add.runs()).isZero();
        calculator.add(1, 2);
        calculator.primitive();
        assertThat(add.runs()).isEqualTo(1);
        assertThatExceptionOfType(StubExecutionException.class).isThrownBy(() -> calculator.add(-1, 2));
        assertThat(add.runs()).as("失敗したときも数える").isEqualTo(2);
        assertThat(other.runs()).as("選ばれなかったスタブ").isZero();

        Stub again = register(Service.class, "add", add.script());
        assertThat(again.runs()).isZero();
        calculator.add(1, 2);
        assertThat(again.runs()).isEqualTo(1);
        assertThat(add.runs()).isEqualTo(2);
    }

    @Test
    void 結果を差し替えた回数を数える() {
        Stub add = register(Service.class, "add", "arg0 < 0 ? foo.bar : arg0 === 0 ? proceed() : 9");
        calculator.add(1, 2);
        calculator.add(0, 2);
        assertThat(add.runs()).isEqualTo(2);
        assertThat(add.replaced()).isEqualTo(1);
        assertThatExceptionOfType(StubExecutionException.class).isThrownBy(() -> calculator.add(-1, 2));
        assertThat(add.replaced()).as("失敗したときは差し替えたと数えない").isEqualTo(1);
        assertThat(add.failed()).isEqualTo(1);
        Stub nothing = register(Service.class, "nothing", "proceed()");
        calculator.nothing();
        assertThat(nothing.replaced()).as("戻り値のないメソッドで元の処理を行った").isZero();
        Stub throwing = register(Service.class, "throwing", "proceed()");
        assertThatCode(() -> calculator.throwing()).doesNotThrowAnyException();
        assertThat(throwing.runs()).isEqualTo(1);
        assertThat(throwing.replaced()).isZero();
        assertThat(register(Service.class, "add", add.script()).replaced()).isZero();
    }

    @Test
    void 元の引数を参照できる() {
        register(Service.class, "add", "arg0 * arg1 * args.length");
        assertThat(calculator.add(3, 4)).isEqualTo(24);
        register(Service.class, "decimal", "arg0.negate()");
        assertThat(calculator.decimal(new BigDecimal("1.10"))).isEqualTo(new BigDecimal("-1.10"));
    }

    @Test
    void 戻り値を宣言の型へ変換する() {
        register(Service.class, "dtos", "[{id: 1}]");
        assertThat(calculator.dtos()).containsExactly(new Dto(1L));
        register(Service.class, "decimal", "'1.10'");
        assertThat(calculator.decimal(BigDecimal.ONE)).isEqualTo(new BigDecimal("1.10"));
        register(Service.class, "decimal", "null");
        assertThat(calculator.decimal(BigDecimal.ONE)).isNull();
        register(Service.class, "nothing", "'捨てられる値'");
        calculator.nothing();
    }

    @Test
    void 非同期のメソッドの戻り値は値だけを書けばよくproceedの値は変えない() {
        register(Service.class, "later", "({id: 1})");
        assertThat(calculator.later()).isCompletedWithValue(new Dto(1L));
        register(Service.class, "later", "null");
        assertThat(calculator.later()).isCompletedWithValue(null);
        register(Service.class, "later", "proceed()");
        assertThat(calculator.later()).isSameAs(LATER);
        register(Service.class, "later", "if (false) null");
        assertThatExceptionOfType(StubExecutionException.class).isThrownBy(() -> calculator.later())
                .withMessageContaining("スクリプトが値を返していません");
    }

    /** 条件に合わないときの proceed() の書き忘れに、気付けるようにする。 */
    @ParameterizedTest
    @ValueSource(strings = { "if (arg0 === null) 1", "const r = 1", "undefined", "({}).missing", "// コメントだけ" })
    void 値を返さなければ失敗にする(String script) {
        Stub stub = register(Service.class, "decimal", script);
        assertThatExceptionOfType(StubExecutionException.class).isThrownBy(() -> calculator.decimal(BigDecimal.ONE))
                .withMessageContaining("Service#decimal(java.math.BigDecimal): スクリプトが値を返していません")
                .withMessageContaining("proceed()");
        assertThat(stub.failed()).isEqualTo(1);
        assertThat(stub.failure()).startsWith("スクリプトが値を返していません");
    }

    /** 対象アプリが例外を捕まえると、理由がどこにも出ないため。 */
    @Test
    void 失敗した理由をログと一覧に残しわざと投げた例外は残さない() {
        ListAppender<ILoggingEvent> events = new ListAppender<>();
        events.start();
        Logger logger = (Logger) LoggerFactory.getLogger(StubInterception.class);
        logger.addAppender(events);
        try {
            Stub stub = register(Service.class, "add", "arg0 === 0 ? 'x' : arg0 === 1 ? missing"
                    + " : (() => { throw new (Java.type('java.lang.IllegalStateException'))('わざと') })()");
            assertThatCode(() -> calculator.add(2, 0)).hasMessage("わざと");
            assertThat(events.list).isEmpty();
            assertThat(stub.failure()).isNull();
            assertThatCode(() -> calculator.add(0, 0)).isInstanceOf(StubExecutionException.class);
            assertThat(stub.failure()).startsWith("値を戻り値の型に変換できません: ");
            assertThatCode(() -> calculator.add(1, 0)).isInstanceOf(StubExecutionException.class);
            assertThat(stub.failure()).startsWith("スクリプトを実行できません: ").contains("missing is not defined");
            assertThat(List.of(stub.runs(), stub.replaced(), stub.failed())).containsExactly(3L, 1L, 2L);
            assertThat(events.list).hasSize(2).allSatisfy(event -> {
                assertThat(event.getLevel()).isEqualTo(Level.WARN);
                assertThat(event.getFormattedMessage()).contains("Service#add(long,long): ");
            });
        } finally {
            logger.detachAppender(events);
        }
    }

    @Test
    void 変換できなければ実行時例外になる() {
        register(Service.class, "primitive", "null");
        assertThatExceptionOfType(StubExecutionException.class).isThrownBy(() -> calculator.primitive())
                .withMessageContaining("Service#primitive()")
                .withCauseInstanceOf(ValueConversionException.class);
    }

    @Test
    void Javaの例外はそのまま投げる() {
        register(Service.class, "throwing", "throw new (Java.type('java.io.IOException'))('checked')");
        assertThatExceptionOfType(IOException.class).isThrownBy(() -> calculator.throwing()).withMessage("checked");
        register(Service.class, "add", "throw new (Java.type('java.lang.IllegalStateException'))('state')");
        assertThatExceptionOfType(IllegalStateException.class).isThrownBy(() -> calculator.add(1, 2))
                .withMessage("state").withNoCause();
    }

    @Test
    void 宣言にないチェック例外はSpringのプロキシが包む() {
        register(Service.class, "undeclared", "throw new (Java.type('java.io.IOException'))('checked')");
        assertThatExceptionOfType(UndeclaredThrowableException.class).isThrownBy(() -> calculator.undeclared())
                .withCauseExactlyInstanceOf(IOException.class);
    }

    @Test
    void voidのメソッドではJavaの値にできない値も捨てる() {
        register(Service.class, "nothing", "() => 1");
        calculator.nothing();
    }

    @Test
    void 型変数をプロキシのインタフェースで解決する() {
        DtoFinder repository = context.getBean("repository", DtoFinder.class);
        register(DtoFinder.class, "findAll", "[{id: 1}]");
        assertThat(repository.findAll()).containsExactly(new Dto(1L));
        registry.clear(null);
        register(Finder.class, "findAll", "[{id: 2}]");
        assertThat(repository.findAll()).containsExactly(new Dto(2L));
        register(Finder.class, "find", "({id: arg0.id() + 1})");
        assertThat(repository.find(new Dto(1L))).isEqualTo(new Dto(2L));
    }

    @Test
    void JavaScriptのエラーは実行時例外になる() {
        register(Service.class, "nothing", "foo.bar");
        assertThatExceptionOfType(StubExecutionException.class).isThrownBy(() -> calculator.nothing())
                .withMessageContaining("Service#nothing()").withMessageContaining("foo is not defined");
    }

    @Test
    void インタフェースやスーパークラスに登録したスタブが効く() {
        register(Calculator.class, "add", "1");
        assertThat(calculator.add(1, 2)).isEqualTo(1);
        assertThat(((Calculator) context.getBean("subService")).add(1, 2)).isEqualTo(1);
        register(Service.class, "add", "2");
        assertThat(calculator.add(1, 2)).isEqualTo(2);
        assertThat(((Calculator) context.getBean("subService")).add(1, 2)).isEqualTo(2);
        register(SubService.class, "add", "3");
        assertThat(calculator.add(1, 2)).isEqualTo(2);
        assertThat(((Calculator) context.getBean("subService")).add(1, 2)).isEqualTo(3);
    }

    @Test
    void 総称型のインタフェースのメソッドに効く() {
        register(Service.class, "find(Dto)", "({id: 1})");
        assertThat(finder.find(new Dto(0L))).isEqualTo(new Dto(1L));
        registry.clear(null);
        register(Finder.class, "find(Object)", "({id: 2})");
        assertThat(finder.find(new Dto(0L))).isEqualTo(new Dto(2L));
    }

    @Test
    void 継承したメソッドとデフォルトメソッドに効く() {
        register(Service.class, "findAll", "[{id: 1}]");
        assertThat(finder.findAll()).containsExactly(new Dto(1L));
        registry.clear(null);
        register(Finder.class, "findAll", "[{id: 2}]");
        assertThat(finder.findAll()).containsExactly(new Dto(2L));
        register(Service.class, "defaultMethod", "'stubbed'");
        assertThat(calculator.defaultMethod()).isEqualTo("stubbed");
    }

    @Test
    void 引数がintとIntegerのように違うだけのメソッドを取り違えない() {
        Numbers numbers = (Numbers) context.getBean("numberService");
        register(NumberService.class, "number(int)", "'stubbed int'");
        assertThat(numbers.number(1)).isEqualTo("stubbed int");
        assertThat(boxedNumber(numbers)).isEqualTo("Integer");

        registry.clear(null);
        register(NumberService.class, "number(Integer)", "'stubbed Integer'");
        assertThat(numbers.number(1)).isEqualTo("int");
        assertThat(boxedNumber(numbers)).isEqualTo("stubbed Integer");
    }

    /**
     * {@code number(Integer)} を呼ぶ。Spring の CGLIB のプロキシは、インタフェースを通して呼ぶと、この2つを取り違えて
     * {@code number(int)} を動かすので、親クラスを通す。
     */
    @SuppressWarnings("unchecked")
    private static String boxedNumber(Numbers numbers) {
        return numbers instanceof NumberService service ? ((NumberBase<Integer>) service).number(1)
                : numbers.number(Integer.valueOf(1));
    }

    /** 元の処理は、公開していないメソッドが選ばれて JVM のエラーになるが、スタブは効く。 */
    @Test
    void 別のパッケージの親の公開していないメソッドと同じ引数のデフォルトメソッドに効く() {
        Described described = (Described) context.getBean("described");
        assertThatExceptionOfType(IllegalAccessError.class).isThrownBy(() -> described.describe("x"));
        register(DescribedChild.class, "describe", "'stubbed:' + arg0");
        assertThat(described.describe("x")).isEqualTo("stubbed:x");
    }

    @Test
    void Bean自体がJDKプロキシでも効く() {
        DtoFinder dtoFinder = context.getBean("dtoFinder", DtoFinder.class);
        assertThat(dtoFinder.findAll()).isEmpty();
        register(DtoFinder.class, "findAll", "[{id: 1}]");
        assertThat(dtoFinder.findAll()).containsExactly(new Dto(1L));
        register(DtoFinder.class, "find", "({id: arg0.id() + 1})");
        assertThat(dtoFinder.find(new Dto(1L))).isEqualTo(new Dto(2L));
    }

    @Test
    void 登録と解除をしながら複数のスレッドから呼び出せる() throws Exception {
        try (ExecutorService executor = Executors.newFixedThreadPool(8)) {
            List<Future<Long>> futures = new ArrayList<>();
            for (int i = 0; i < 200; i++) {
                int n = i;
                futures.add(executor.submit(() -> {
                    if (n % 2 == 0) {
                        register(Service.class, "add", "9999");
                    } else {
                        registry.remove(Service.class.getName(), "add");
                    }
                    return calculator.add(1, 2);
                }));
            }
            for (Future<Long> future : futures) {
                assertThat(future.get()).isIn(3L, 9999L);
            }
        }
    }
}
