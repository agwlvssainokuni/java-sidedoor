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

package cherry.sidedoor.record;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.lang.reflect.Proxy;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.util.AbstractList;
import java.util.AbstractMap;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Calendar;
import java.util.Collection;
import java.util.Collections;
import java.util.Date;
import java.util.EnumSet;
import java.util.GregorianCalendar;
import java.util.HashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalDouble;
import java.util.OptionalInt;
import java.util.OptionalLong;
import java.util.Set;
import java.util.TimeZone;
import java.util.TreeMap;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Supplier;
import java.util.stream.IntStream;
import java.util.stream.Stream;

import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.aop.framework.ProxyFactory;

/** 引数や戻り値の要約。アプリやフレームワークのクラスのメソッドは、1つも呼ばない。 */
// 項目は要約だけが読む。古い日付の型や StringBuilder は、要約する値の例として使う。
@SuppressWarnings({ "UnusedVariable", "JavaUtilDate", "UnnecessaryStringBuilder" })
class ValueSummaryTest {

    enum Status {

        ACTIVE {
            @Override
            public String toString() {
                throw new AssertionError("toString が呼ばれました");
            }
        }
    }

    static class Base {

        static String shared = "static";

        private final Long id;

        Base(Long id) {
            this.id = id;
        }
    }

    /** どのメソッドを呼んでも失敗する、アプリのクラス。 */
    static class Customer extends Base {

        private final String name;

        private final @Nullable Object extra;

        Customer(Long id, String name, @Nullable Object extra) {
            super(id);
            this.name = name;
            this.extra = extra;
        }

        public String getName() {
            throw new AssertionError("getter が呼ばれました");
        }

        @Override
        public String toString() {
            throw new AssertionError("toString が呼ばれました");
        }

        @Override
        public boolean equals(@Nullable Object other) {
            throw new AssertionError("equals が呼ばれました");
        }

        @Override
        public int hashCode() {
            throw new AssertionError("hashCode が呼ばれました");
        }
    }

    record Pair(Object left, Object right) {
    }

    static class NoFields {
    }

    /** 遅延読込みのコレクションのように、触れると読込みが起きるもの。 */
    static class LazyList<E> extends AbstractList<E> {

        static int loaded;

        @Override
        public E get(int index) {
            loaded++;
            throw new AssertionError("get が呼ばれました");
        }

        @Override
        public int size() {
            loaded++;
            throw new AssertionError("size が呼ばれました");
        }

        @Override
        public boolean isEmpty() {
            loaded++;
            throw new AssertionError("isEmpty が呼ばれました");
        }

        @Override
        public Iterator<E> iterator() {
            loaded++;
            throw new AssertionError("iterator が呼ばれました");
        }
    }

    static class LazyMap extends AbstractMap<String, Object> {

        @Override
        public Set<Entry<String, Object>> entrySet() {
            LazyList.loaded++;
            throw new AssertionError("entrySet が呼ばれました");
        }
    }

    /** JDK のクラスを継承した、アプリのクラス。 */
    @SuppressWarnings("serial")
    static class Money extends BigDecimal {

        Money(String value) {
            super(value);
        }

        @Override
        public String toString() {
            throw new AssertionError("toString が呼ばれました");
        }

        @Override
        public int signum() {
            throw new AssertionError("signum が呼ばれました");
        }
    }

    /** Hibernate のバイトコード拡張で、読み込んでいない項目があるエンティティの形。 */
    static class Enhanced {

        private final Long id = 1L;

        private final String name = "bob";

        private final @Nullable Object orders = null;

        private final int quantity = 0;

        private final transient @Nullable Object $$_hibernate_attributeInterceptor;

        Enhanced(@Nullable Object interceptor) {
            this.$$_hibernate_attributeInterceptor = interceptor;
        }
    }

    private static String text(@Nullable Object value) {
        return ValueSummary.of(value, SecretMask.NONE, SecretMask.Scope.SHAPE).text();
    }

    static Stream<Arguments> 標準の型() {
        return Stream.of(
                Arguments.of(null, "null"),
                Arguments.of("bob", "\"bob\""),
                Arguments.of("", "\"\""),
                Arguments.of("a\"b\\c\n\t\u0001", "\"a\\\"b\\\\c\\n\\t\\u0001\""),
                Arguments.of(new StringBuilder("sb"), "\"sb\""),
                Arguments.of('c', "'c'"),
                Arguments.of(true, "true"),
                Arguments.of(1, "1"),
                Arguments.of(-2L, "-2"),
                Arguments.of(1.5, "1.5"),
                Arguments.of(Double.NaN, "NaN"),
                Arguments.of(new BigDecimal("1.10"), "1.10"),
                Arguments.of(new BigInteger("12345678901234567890"), "12345678901234567890"),
                Arguments.of(new AtomicInteger(3), "3"),
                Arguments.of(new AtomicBoolean(true), "true"),
                Arguments.of(Status.ACTIVE, "ACTIVE"),
                Arguments.of(TimeUnit.DAYS, "DAYS"),
                Arguments.of(LocalDate.of(2026, 1, 2), "2026-01-02"),
                Arguments.of(LocalDateTime.of(2026, 1, 2, 3, 4), "2026-01-02T03:04"),
                Arguments.of(Duration.ofMinutes(5), "PT5M"),
                Arguments.of(ZoneId.of("Asia/Tokyo"), "Asia/Tokyo"),
                Arguments.of(java.sql.Date.valueOf("2026-01-02"), "2026-01-02"),
                Arguments.of(java.sql.Timestamp.valueOf("2026-01-02 03:04:05.678"), "2026-01-02 03:04:05.678"),
                Arguments.of(TimeZone.getTimeZone("Asia/Tokyo"), "Asia/Tokyo"),
                Arguments.of(new UUID(0, 1), "00000000-0000-0000-0000-000000000001"),
                Arguments.of(URI.create("http://a/b"), "http://a/b"),
                Arguments.of(Path.of("a", "b"), Path.of("a", "b").toString()),
                Arguments.of(StandardCharsets.UTF_8, "UTF-8"),
                Arguments.of(String.class, "String.class"),
                Arguments.of(Optional.empty(), "Optional.empty"),
                Arguments.of(Optional.of("x"), "Optional[\"x\"]"),
                Arguments.of(OptionalInt.of(1), "OptionalInt[1]"),
                Arguments.of(OptionalLong.empty(), "OptionalLong.empty"),
                Arguments.of(OptionalDouble.of(0), "OptionalDouble[0.0]"));
    }

    @ParameterizedTest
    @MethodSource("標準の型")
    void 標準の型の値を短く表す(@Nullable Object value, String expected) {
        assertThat(text(value)).isEqualTo(expected);
    }

    @Test
    void Dateは時差の付いた日時で表す() {
        Date date = new Date(1_767_290_645_678L);
        assertThat(OffsetDateTime.parse(text(date)).toInstant()).isEqualTo(date.toInstant());
        assertThat(text(date)).contains(".678");
    }

    /** これらの表示を得ると、値を設定している途中のものの結果が変わったり、内側の値のメソッドを呼んだりする。 */
    @Test
    void 表示を得ると影響しうる標準の型は型の名前だけにする() {
        Calendar calendar = new GregorianCalendar(2026, Calendar.JANUARY, 31);
        calendar.set(Calendar.MONTH, Calendar.FEBRUARY);
        assertThat(text(calendar)).isEqualTo("GregorianCalendar");
        calendar.set(Calendar.DAY_OF_MONTH, 1);
        assertThat(calendar.get(Calendar.MONTH)).isEqualTo(Calendar.FEBRUARY);

        assertThat(text(new AtomicReference<>(new Customer(1L, "bob", null)))).isEqualTo("AtomicReference");
        assertThat(text(Stream.of(1))).isEqualTo("Head");
        assertThat(text(new IllegalStateException("x"))).isEqualTo("IllegalStateException");
        assertThat(text(new Object())).isEqualTo("Object");
    }

    @Test
    void 標準のコレクションと配列は要素を並べる() {
        assertThat(text(List.of())).isEqualTo("[]");
        assertThat(text(Arrays.asList("a", null, 1))).isEqualTo("[\"a\", null, 1]");
        assertThat(text(new ArrayList<>(List.of(1, 2, 3)).subList(0, 2))).isEqualTo("[1, 2]");
        assertThat(text(new LinkedHashSet<>(List.of("a", "b")))).isEqualTo("[\"a\", \"b\"]");
        assertThat(text(Stream.of(1, null).toList())).isEqualTo("[1, null]");
        assertThat(text(EnumSet.of(TimeUnit.DAYS))).isEqualTo("[DAYS]");
        assertThat(text(new HashMap<>(Map.of("a", 1)).keySet())).isEqualTo("[\"a\"]");
        assertThat(text(new int[] { 1, 2 })).isEqualTo("[1, 2]");
        assertThat(text(new String[] { "a" })).isEqualTo("[\"a\"]");
        assertThat(text(new TreeMap<>(Map.of("a", 1, "b", 2)))).isEqualTo("{\"a\"=1, \"b\"=2}");
        assertThat(text(Map.of())).isEqualTo("{}");
    }

    @Test
    void アプリのクラスは単純名と項目で表しメソッドを呼ばない() {
        assertThat(text(new Customer(1L, "bob", null))).isEqualTo("Customer{id=1, name=\"bob\", extra=null}");
        assertThat(text(Optional.of(new Customer(1L, "bob", 2))))
                .isEqualTo("Optional[Customer{id=1, name=\"bob\", extra=2}]");
        assertThat(text(List.of(new Pair("a", 1), new Pair("b", 2))))
                .isEqualTo("[Pair{left=\"a\", right=1}, Pair{left=\"b\", right=2}]");
        assertThat(text(Map.of("a", List.of(new Pair(1, 2))))).isEqualTo("{\"a\"=[Pair{left=1, right=2}]}");
        assertThat(text(new NoFields())).isEqualTo("NoFields");
    }

    @Test
    void 項目の値は標準の型なら短く表しそれ以外は型の名前だけにする() {
        assertThat(text(new Pair(new Customer(1L, "bob", null), Optional.of(new Customer(2L, "x", null)))))
                .isEqualTo("Pair{left=Customer, right=Optional[Customer]}");
        assertThat(text(new Pair(List.of(1, 2), Map.of("a", 1)))).isEqualTo("Pair{left=List(2件), right=Map(1件)}");
        assertThat(text(new Pair(new int[3], new Customer[0]))).isEqualTo("Pair{left=int[](3件), right=Customer[](0件)}");
        assertThat(text(new Pair(LocalDate.EPOCH, Status.ACTIVE))).isEqualTo("Pair{left=1970-01-01, right=ACTIVE}");
    }

    @Test
    void 循環した参照でも終わる() {
        List<Object> list = new ArrayList<>();
        list.add(list);
        assertThat(text(list)).isEqualTo("[[List(1件)]]");
        Object[] holder = new Object[1];
        holder[0] = new Pair(holder, holder);
        assertThat(text(holder)).isEqualTo("[Pair{left=Object[](1件), right=Object[](1件)}]");
    }

    @Test
    void 標準のもの以外のコレクションは型の名前だけにし中身に触れない() {
        LazyList.loaded = 0;
        LazyList<Object> lazy = new LazyList<>();
        assertThat(text(lazy)).isEqualTo("LazyList");
        assertThat(text(new LazyMap())).isEqualTo("LazyMap");
        assertThat(text(new Pair(lazy, new LazyMap()))).isEqualTo("Pair{left=LazyList, right=LazyMap}");
        assertThat(LazyList.loaded).isZero();
    }

    /** 標準のクラスでも、ほかのコレクションを包むものは、包んだもののメソッドを呼んでしまう。 */
    @Test
    void ほかのコレクションを包む標準のコレクションの中身にも触れない() {
        LazyList.loaded = 0;
        LazyList<Object> lazy = new LazyList<>();
        for (Collection<Object> wrapper : List.of(Collections.unmodifiableList(lazy),
                Collections.synchronizedList(lazy), Collections.checkedList(lazy, Object.class))) {
            assertThat(text(wrapper)).isEqualTo(wrapper.getClass().getSimpleName());
            assertThat(text(new Pair(wrapper, 1))).startsWith("Pair{left=" + wrapper.getClass().getSimpleName() + ",");
            assertThat(ValueSummary.of(wrapper, SecretMask.NONE, SecretMask.Scope.SHAPE).absent()).isFalse();
        }
        assertThat(text(Collections.unmodifiableMap(new LazyMap()))).isEqualTo("UnmodifiableMap");
        assertThat(LazyList.loaded).isZero();
    }

    @Test
    void JDKのクラスを継承したアプリのクラスのメソッドも呼ばない() {
        assertThat(text(new Money("1.10"))).isEqualTo("Money");
        assertThat(ValueSummary.of(new Money("0"), SecretMask.NONE, SecretMask.Scope.SHAPE).absent()).isFalse();
    }

    /** プロキシの項目を読んでも、元のオブジェクトの値は得られない。 */
    @Test
    void プロキシとラムダ式はそうと分かるように表す() {
        ProxyFactory factory = new ProxyFactory(new Target());
        factory.setProxyTargetClass(true);
        assertThat(text(factory.getProxy())).isEqualTo("Target(プロキシ)");
        assertThat(text(new Target$HibernateProxy())).isEqualTo("Target(プロキシ)");
        Object jdk = Proxy.newProxyInstance(getClass().getClassLoader(), new Class<?>[] { Named.class },
                (proxy, method, args) -> {
                    throw new AssertionError("プロキシのメソッドが呼ばれました: " + method);
                });
        assertThat(text(jdk)).isEqualTo("Named(プロキシ)");
        assertThat(text(new Pair(jdk, 1))).isEqualTo("Pair{left=Named(プロキシ), right=1}");
        Supplier<String> lambda = () -> "x";
        assertThat(text(lambda)).isEqualTo("Supplier(ラムダ式)");
    }

    interface Named {

        String getName();
    }

    static class Target {

        private final @Nullable String name = null;
    }

    /** 名前の付け方だけを Hibernate に合わせたもの。 */
    static class Target$HibernateProxy extends Target {
    }

    /** 読み込んでいない項目は null や 0 のままなので、本当の値かどうかが分からない。 */
    @Test
    void バイトコードを拡張したエンティティの未読込みかもしれない項目は分からないと示す() {
        assertThat(text(new Enhanced(new Object()))).isEqualTo("Enhanced{id=1, name=\"bob\", orders=?, quantity=?}");
        assertThat(text(new Enhanced(null))).isEqualTo("Enhanced{id=1, name=\"bob\", orders=null, quantity=0}");
    }

    @Test
    void 長い文字列は切って全体の長さを示す() {
        assertThat(text("a".repeat(100))).isEqualTo("\"" + "a".repeat(100) + "\"");
        assertThat(text("a".repeat(101))).isEqualTo("\"" + "a".repeat(100) + "…\"(全101文字)");
        // 絵文字の途中では切らない。
        assertThat(text("a".repeat(99) + "😀b")).isEqualTo("\"" + "a".repeat(99) + "…\"(全102文字)");
    }

    @Test
    void 多い要素と項目は切って全体の件数を示す() {
        assertThat(text(IntStream.range(0, 10).toArray())).isEqualTo("[0, 1, 2, 3, 4, 5, 6, 7, 8, 9]");
        assertThat(text(IntStream.range(0, 11).boxed().toList())).isEqualTo("[0, 1, 2, 3, 4, 5, 6, 7, 8, 9, …(全11件)]");
        Map<Integer, Integer> map = new LinkedHashMap<>();
        IntStream.range(0, 11).forEach(i -> map.put(i, i));
        assertThat(text(map)).endsWith(", 9=9, …(全11件)}");
        assertThat(text(new Wide())).contains("f20=0").doesNotContain("f21").endsWith("…(全21項目)}");
    }

    @Test
    void 全体が長ければ切る() {
        List<Pair> pairs = IntStream.range(0, 10).mapToObj(i -> new Pair("a".repeat(100), i)).toList();
        assertThat(text(pairs)).hasSize(501).startsWith("[Pair{left=").endsWith("…");
        assertThat(text(BigInteger.TEN.pow(100_000))).isEqualTo("BigInteger(332193ビット)");
        assertThat(text(new BigDecimal(BigInteger.TEN.pow(100_000)))).isEqualTo("BigDecimal(332193ビット)");
        assertThat(text(new BigDecimal("1E+1000000000"))).isEqualTo("1E+1000000000");
    }

    static class Wide {

        int f1, f2, f3, f4, f5, f6, f7, f8, f9, f10, f11, f12, f13, f14, f15, f16, f17, f18, f19, f20, f21;
    }

    /** 反復の途中でほかのスレッドが変更したのと同じ状態のコレクション。 */
    @Test
    void 要約に失敗した部分だけを理由に置き換える() {
        List<Object> list = new ArrayList<>(List.of(1, 2));
        List<Object> view = list.subList(0, 1);
        list.add(3);
        assertThat(text(view)).isEqualTo("SubList(要約できません: ConcurrentModificationException)");
        assertThat(ValueSummary.of(view, SecretMask.NONE, SecretMask.Scope.SHAPE).absent()).isFalse();
        assertThat(text(new Pair(view, 1)))
                .isEqualTo("Pair{left=SubList(要約できません: ConcurrentModificationException), right=1}");
    }

    static class Missing {
    }

    public static class Dependent {

        public Dependent() {
        }

        @Nullable Missing missing;
    }

    /** 任意の依存がないアプリでは、クラスを調べるだけで {@link LinkageError} になることがある。 */
    @Test
    void クラスを調べられなくても例外を投げない() throws Exception {
        ClassLoader loader = new ClassLoader(ClassLoader.getPlatformClassLoader()) {
            @Override
            protected Class<?> findClass(String name) throws ClassNotFoundException {
                if (!name.equals(Dependent.class.getName())) {
                    throw new ClassNotFoundException(name);
                }
                try (InputStream in = Dependent.class.getResourceAsStream("ValueSummaryTest$Dependent.class")) {
                    byte[] bytes = in.readAllBytes();
                    return defineClass(name, bytes, 0, bytes.length);
                } catch (IOException e) {
                    throw new UncheckedIOException(e);
                }
            }
        };
        Object value = loader.loadClass(Dependent.class.getName()).getConstructor().newInstance();
        assertThat(text(value)).isEqualTo("ValueSummaryTest$Dependent(要約できません: NoClassDefFoundError)");
        assertThat(text(List.of(1, value))).startsWith("[1, ValueSummaryTest$Dependent(");
        assertThat(new SnapshotReader(SecretMask.NONE, 10).readArgument(value, SecretMask.Scope.SHAPE))
                .isEqualTo(new ValueSnapshot.Omitted("ValueSummaryTest$Dependent(NoClassDefFoundError)"));
    }

    static Stream<Arguments> 値の有無() {
        return Stream.of(
                Arguments.of(null, true),
                Arguments.of("", true), Arguments.of(" ", false),
                Arguments.of(new StringBuilder(), true),
                Arguments.of(0, true), Arguments.of(1, false), Arguments.of(0L, true), Arguments.of((short) 0, true),
                Arguments.of(0.0, true), Arguments.of(-0.0f, true), Arguments.of(0.5, false),
                Arguments.of(Double.NaN, false),
                Arguments.of(new BigDecimal("0.00"), true), Arguments.of(new BigDecimal("0.01"), false),
                Arguments.of(BigInteger.ZERO, true), Arguments.of(new AtomicInteger(), true),
                Arguments.of(false, true), Arguments.of(true, false), Arguments.of(new AtomicBoolean(), true),
                Arguments.of(Optional.empty(), true), Arguments.of(Optional.of(""), false),
                Arguments.of(OptionalInt.empty(), true), Arguments.of(OptionalInt.of(0), false),
                Arguments.of(OptionalLong.empty(), true), Arguments.of(OptionalDouble.empty(), true),
                Arguments.of(List.of(), true), Arguments.of(new ArrayList<>(), true), Arguments.of(List.of(1), false),
                Arguments.of(new HashMap<>(), true), Arguments.of(Map.of(1, 1), false),
                Arguments.of(new int[0], true), Arguments.of(new String[1], false),
                Arguments.of(new Customer(1L, "", null), false), Arguments.of(new LazyList<>(), false),
                Arguments.of('\0', false), Arguments.of(Status.ACTIVE, false));
    }

    @ParameterizedTest
    @MethodSource("値の有無")
    void 値がnullや空かどうかを値から判定する(@Nullable Object value, boolean absent) {
        assertThat(ValueSummary.of(value, SecretMask.NONE, SecretMask.Scope.SHAPE).absent()).isEqualTo(absent);
    }
}
