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

import java.lang.reflect.Proxy;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.function.Supplier;
import java.util.stream.Stream;

import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.context.support.StaticApplicationContext;

/** スクリプトの {@code copy}。 */
class CopyTest {

    private static final Stock STOCK = new Stock("P1", null, new BigDecimal("12.30"), 3, List.of("a"));

    private final int offset = Integer.parseInt("7");

    private final ScriptEvaluator evaluator = new ScriptEvaluator(new StaticApplicationContext(),
            getClass().getClassLoader());

    enum Status {

        ACTIVE, CLOSED
    }

    /** スクリプトから取得メソッドを呼べるよう、公開する。 */
    public record Stock(String code, @Nullable String name, BigDecimal price, int quantity, List<String> tags) {

        public Stock {
            if (quantity < 0) {
                throw new IllegalArgumentException("在庫が負です");
            }
        }
    }

    public record Line(Stock stock, Optional<String> memo) {
    }

    abstract static class Base {

        @Nullable Long id;

        @Nullable String note = "親の初めの値";
    }

    /** コンストラクタは、写すときには動かない。 */
    static class Member extends Base {

        private static int created;

        private String email;

        private Status status = Status.ACTIVE;

        private transient int visits;

        private @Nullable LocalDate since;

        @SuppressWarnings("HidingField") // 子の同じ名前の項目と取り違えないこと。
        private @Nullable String note;

        private final List<String> log = new ArrayList<>();

        private @Nullable Member friend;

        protected Member() {
            this("初めの値");
        }

        Member(String email) {
            this.email = email;
            this.note = "初めの値";
            created++;
        }
    }

    private @Nullable Object eval(String script, @Nullable Object... args) {
        return evaluator.evaluate(script, args).value();
    }

    @Test
    void レコードの一部だけを変え元のものは変えない() {
        assertThat(eval("copy(arg0, {quantity: 0})", STOCK))
                .isEqualTo(new Stock("P1", null, new BigDecimal("12.30"), 0, List.of("a")));
        assertThat(eval("copy(arg0, {name: 'ペン', price: '800.00', tags: []})", STOCK))
                .isEqualTo(new Stock("P1", "ペン", new BigDecimal("800.00"), 3, List.of()));
        assertThat(eval("copy(arg0, {code: null})", STOCK)).extracting("code").isNull();
        assertThat(eval("copy(arg0, {})", STOCK)).isEqualTo(STOCK).isNotSameAs(STOCK);
        assertThat(STOCK.quantity()).isEqualTo(3);
    }

    /** 中身までは写さず、同じオブジェクトを指す。 */
    @Test
    void クラスは親のものも含めて項目を直に写す() {
        Member member = new Member("a");
        member.id = 7L;
        member.status = Status.CLOSED;
        member.note = null;
        member.visits = 2;
        member.friend = member;
        member.log.add("作成");
        int created = Member.created;

        assertThat(eval("copy(arg0, {email: 'b', since: '2026-01-02', id: 8})", member))
                .isInstanceOfSatisfying(Member.class, copy -> {
                    assertThat(copy).isNotSameAs(member);
                    assertThat(copy.email).isEqualTo("b");
                    assertThat(copy.since).isEqualTo("2026-01-02");
                    assertThat(copy.id).isEqualTo(8L);
                    assertThat(copy.status).isEqualTo(Status.CLOSED);
                    assertThat(copy.note).isNull();
                    assertThat(copy.visits).isEqualTo(2);
                    assertThat(copy.log).isSameAs(member.log).containsExactly("作成");
                    assertThat(copy.friend).isSameAs(member);
                });
        assertThat(member).extracting(each -> each.email, each -> each.since, each -> each.id)
                .containsExactly("a", null, 7L);
        assertThat(Member.created).isEqualTo(created);
    }

    @Test
    void 親と同じ名前の項目は子のほうを変え親のほうは写す() {
        Member member = new Member("a");
        ((Base) member).note = "親";
        assertThat(eval("copy(arg0, {note: 'x'})", member)).isInstanceOfSatisfying(Member.class, copy -> {
            assertThat(copy.note).isEqualTo("x");
            assertThat(((Base) copy).note).isEqualTo("親");
        });
    }

    abstract static class Priced {

        int price = 5;

        abstract int total();
    }

    /** 外側のオブジェクトや、外の変数の値は、コンパイラが加えた項目に入っている。 */
    @Test
    void 内部クラスは外側のものも写す() {
        int quantity = Integer.parseInt("3");
        Priced priced = new Priced() {
            @Override
            int total() {
                return price * quantity + CopyTest.this.offset;
            }
        };
        assertThat(eval("copy(arg0, {price: 50})", priced)).isInstanceOfSatisfying(Priced.class,
                copy -> assertThat(copy.total()).isEqualTo(157));
    }

    @Test
    void 内側のオブジェクトも写して変えられる() {
        Line line = new Line(STOCK, Optional.of("急ぎ"));
        assertThat(eval("copy(arg0, {stock: copy(arg0.stock(), {quantity: 9})})", line))
                .isEqualTo(new Line(new Stock("P1", null, new BigDecimal("12.30"), 9, List.of("a")), line.memo()));
        assertThat(eval("copy(arg0, {memo: null})", line)).isEqualTo(new Line(STOCK, Optional.empty()));
        // 内側をオブジェクトリテラルで書くと、写さずに作り直す。
        assertThat(eval("copy(arg0, {stock: {code: 'P2', price: 1, quantity: 1}})", line))
                .isEqualTo(new Line(new Stock("P2", null, BigDecimal.ONE, 1, null), line.memo()));
    }

    enum Level {

        LOW, HIGH {
            @Override
            int points() {
                return 2;
            }
        };

        int points() {
            return 1;
        }
    }

    /** API の応答などを包む、総称型。 */
    public record Response<T>(@Nullable T data, int status) {
    }

    static class Holder<T> {

        final T data;

        @Nullable T @Nullable [] array;

        Holder(T data) {
            this.data = data;
        }
    }

    static class StockHolder extends Holder<@Nullable Stock> {

        StockHolder() {
            super(null);
        }
    }

    /** 親の型変数が、子の型変数のままになっている。 */
    static class ListHolder<E> extends Holder<List<E>> {

        ListHolder(List<E> data) {
            super(data);
        }
    }

    /** 上限だけでは、Long か Integer かが決まらない。 */
    record Range<N extends Number>(N from, N to) {
    }

    /** 型変数が自身を参照する。 */
    static class Node<N extends Node<N>> {

        @Nullable N next;

        int depth;
    }

    @SuppressWarnings("rawtypes")
    static class RawNode extends Node {
    }

    record Items<K, T>(List<T> items, Map<K, T> index, Optional<T> first) {
    }

    private static final String LITERAL = "{code: 'P2', price: '1.50', quantity: 1, tags: []}";

    private static final Stock P2 = new Stock("P2", null, new BigDecimal("1.50"), 1, List.of());

    static Stream<Arguments> 総称型の項目() {
        return Stream.of(
                Arguments.of(STOCK, LITERAL, P2),
                Arguments.of(STOCK, "copy(arg0.data(), {quantity: 1})",
                        new Stock("P1", null, new BigDecimal("12.30"), 1, List.of("a"))),
                Arguments.of(STOCK, "null", null),
                Arguments.of(5L, "6", 6L),
                Arguments.of(5, "6", 6),
                Arguments.of("a", "'b'", "b"),
                Arguments.of(BigDecimal.ONE, "'12.30'", new BigDecimal("12.30")),
                Arguments.of(Level.HIGH, "'LOW'", Level.LOW),
                Arguments.of(LocalDate.of(2026, 1, 2), "'2026-01-03'", LocalDate.of(2026, 1, 3)),
                Arguments.of(List.of(5L, 6L), "[7, null]", Arrays.asList(7L, null)),
                Arguments.of(new HashSet<>(Arrays.asList(null, STOCK)), "[" + LITERAL + "]", List.of(P2)),
                Arguments.of(Map.of(1L, STOCK), "{2: " + LITERAL + "}", Map.of(2L, P2)),
                Arguments.of(Map.of("a", 1L), "{b: 2}", Map.of("b", 2L)),
                Arguments.of(new Stock[0], "[" + LITERAL + "]", new Stock[] { P2 }),
                // 元の値がなければ型が決まらないので、単独の値や、Java の値はそのまま入れる。
                Arguments.of(null, "'a'", "a"),
                Arguments.of(null, "[1, 'a', true]", List.of(1, "a", true)),
                Arguments.of(List.of(), "[args[0].status()]", List.of(200)),
                Arguments.of(List.of(1L, "a"), "[2]", List.of(2)),
                Arguments.of(5L, "Java.type('java.math.BigDecimal').TEN", BigDecimal.TEN),
                Arguments.of(null, "make('" + Response.class.getName() + "', {data: 'a'})", new Response<>("a", 0)));
    }

    /** 宣言の型のままに変換すると、Map や Integer が入り、使われるまで誤りに気付けない。 */
    @ParameterizedTest
    @MethodSource
    void 総称型の項目(@Nullable Object data, String value, @Nullable Object expected) {
        Object copied = eval("copy(arg0, {data: " + value + "})", new Response<>(data, 200));
        assertThat(copied).isInstanceOfSatisfying(Response.class, response -> {
            assertThat(response.data()).isEqualTo(expected);
            assertThat(response.status()).isEqualTo(200);
        });
    }

    @Test
    void 総称型の項目は並びの中も元の値に合わせる() {
        Items<Long, Stock> items = new Items<>(List.of(STOCK, STOCK), Map.of(1L, STOCK), Optional.of(STOCK));
        assertThat(eval("copy(arg0, {items: [%s], index: {2: %s}})".formatted(LITERAL, LITERAL), items))
                .isEqualTo(new Items<>(List.of(P2), Map.of(2L, P2), Optional.of(STOCK)));
        assertThat(eval("copy(arg0, {items: [], first: null})", items))
                .isEqualTo(new Items<>(List.of(), Map.of(1L, STOCK), Optional.empty()));

        Holder<Stock> holder = new Holder<>(STOCK);
        holder.array = new Stock[] { STOCK };
        assertThat(eval("copy(arg0, {data: %s, array: [%s]})".formatted(LITERAL, LITERAL), holder))
                .isInstanceOfSatisfying(Holder.class, copy -> {
                    assertThat(copy.data).isEqualTo(P2);
                    assertThat(copy.array).containsExactly(P2);
                });
    }

    @Test
    void 型変数の上限や子の型変数までしか分からない項目も元の値に合わせる() {
        assertThat(eval("copy(arg0, {to: 9})", new Range<>(1L, 5L))).isEqualTo(new Range<>(1L, 9L));
        assertThat(eval("copy(arg0, {data: [9]})", new ListHolder<>(List.of(1L))))
                .isInstanceOfSatisfying(ListHolder.class, copy -> assertThat(copy.data).isEqualTo(List.of(9L)));
        assertThat(eval("copy(arg0, new Map([['to', 9]]))", new Range<>(1L, 5L))).isEqualTo(new Range<>(1L, 9L));
        assertThat(eval("copy(arg0, {next: arg0, depth: 1})", new RawNode())).isInstanceOfSatisfying(RawNode.class,
                copy -> assertThat(copy.next).isInstanceOf(RawNode.class).isNotSameAs(copy));
    }

    /** 親の型変数が決まっていれば、元の値がなくても変換できる。 */
    @Test
    void 親クラスで型が決まる項目は宣言の型へ変換する() {
        assertThat(eval("copy(arg0, {data: %s})".formatted(LITERAL), new StockHolder()))
                .isInstanceOfSatisfying(StockHolder.class, copy -> assertThat(copy.data).isEqualTo(P2));
    }

    static Stream<Arguments> 型の決まらない総称型の項目() {
        return Stream.of(
                Arguments.of(null, "{a: 1}"),
                Arguments.of(null, "[{a: 1}]"),
                Arguments.of(List.of(), "[{a: 1}]"),
                Arguments.of(List.of(STOCK, "a"), "[{a: 1}]"),
                Arguments.of(BigDecimal.ONE, "{a: 1}"),
                Arguments.of(new Target$HibernateProxy(), "{a: 1}"),
                Arguments.of(new Response<>(STOCK, 200), "{data: " + LITERAL + ", status: 1}"),
                Arguments.of(Optional.of(5L), "6"),
                Arguments.of(List.of(5L), "6"),
                Arguments.of(Map.of(), "[1]"));
    }

    @ParameterizedTest
    @MethodSource
    void 型の決まらない総称型の項目(@Nullable Object data, String value) {
        assertMisuse("copy(arg0, {data: " + value + "})", new Response<>(data, 200),
                "CopyTest$Response の項目 data: 総称型の項目で、型が決まらないので、スクリプトの値からは作れません。make(");
    }

    @Test
    void 総称型の項目でも書き間違いはエラーになる() {
        assertMisuse("copy(arg0, {data: {kode: 'a', quantity: 1}})", new Response<>(STOCK, 200), "kode");
        assertMisuse("copy(arg0, {data: 1.5})", new Response<>(1L, 200), "java.lang.Long に変換できません");
    }

    @Test
    void proceedの結果はOptionalや並びの中のものも写せる() {
        Stock empty = new Stock("P1", null, new BigDecimal("12.30"), 0, List.of("a"));
        // 変える所がなくても、元の処理の結果そのものではない。
        assertThat(proceed("copy(proceed(), {})", STOCK)).isEqualTo(new ScriptResult(STOCK, false, false));
        assertThat(proceed("copy(proceed(), {quantity: 0})", STOCK).value()).isEqualTo(empty);

        String optional = "proceed().map(each => copy(each, {quantity: 0}))";
        assertThat(proceed(optional, Optional.of(STOCK)).value()).isEqualTo(Optional.of(empty));
        assertThat(proceed(optional, Optional.empty()).value()).isEqualTo(Optional.empty());

        assertThat(proceed(optional, Stream.of(STOCK)).value())
                .isInstanceOfSatisfying(Stream.class, copies -> assertThat(copies.toArray()).containsExactly(empty));
        assertThat(proceed("proceed().thenApply(each => copy(each, {quantity: 0}))",
                CompletableFuture.completedFuture(STOCK)).value())
                .isInstanceOfSatisfying(CompletableFuture.class, copy -> assertThat(copy.join()).isEqualTo(empty));

        String all = "Array.from(proceed()).map(each => copy(each, {quantity: 0}))";
        assertThat(proceed(all, List.of(STOCK, STOCK)).value()).isEqualTo(List.of(empty, empty));
        assertThat(proceed(all, Set.of(STOCK)).value()).isEqualTo(List.of(empty));
        assertThat(proceed(all, new Stock[] { STOCK }).value()).isEqualTo(List.of(empty));
    }

    private ScriptResult proceed(String script, Object result) {
        return evaluator.evaluate(script, () -> result, new Object[0]);
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', textBlock = """
            copy()                                  | copy(proceed(), {price: 0}) のように
            copy(arg0)                              | copy(proceed(), {price: 0}) のように
            copy(arg0, {}, 1)                       | copy(proceed(), {price: 0}) のように
            copy(arg0, [1])                         | copy(proceed(), {price: 0}) のように
            copy(arg0, null)                        | copy(proceed(), {price: 0}) のように
            copy({name: 'a'}, {})                   | copy(proceed(), {price: 0}) のように
            copy('a', {})                           | copy(proceed(), {price: 0}) のように
            copy(null, {})                          | 値 === null ? null : copy(値, {…}) のように
            copy(arg0, {name: undefined})           | 項目 name の値が undefined です。null にするなら null と書いてください
            copy(arg0, {name: arg0.nmae})           | getName() のように、メソッドを呼んでください
            copy(arg0, {amount: 1})                 | CopyTest$Stock に項目 amount はありません(code、name、price、quantity、tags)
            copy(arg0, {quantity: 1.5})             | CopyTest$Stock の項目 quantity: java.lang.Double の値を
            copy(arg0, {quantity: null})            | の項目 quantity: null は int に変換できません
            copy(arg0, {quantity: -1})              | 在庫が負です
            copy(arg0, {name: arg0.code})           | 値にできません
            copy(arg0.code, {})                     | code() のように、括弧を付けて呼び出してください
            [arg0].map(each => copy(each, {x: 1}))  | に項目 x はありません
            copy                                    | copy は関数なので、値にできません。copy(値, {…}) と書いて呼び出してください
            """)
    void 使い方の誤りはスクリプトのエラーになる(String script, String message) {
        assertMisuse(script, STOCK, message);
    }

    private void assertMisuse(String script, Object argument, String message) {
        assertThatExceptionOfType(ScriptException.class).isThrownBy(() -> eval(script, argument))
                .withMessageContaining(message).satisfies(e -> assertThat(e.hostException()).isNull());
    }

    static class Target$HibernateProxy {
    }

    static class Names extends ArrayList<String> {

        private static final long serialVersionUID = 1L;
    }

    static Stream<Arguments> 写せない値() {
        String optional = "proceed().map(each => copy(each, {…})) のように、中の値を写してください";
        String items = "Array.from(proceed()).map(each => copy(each, {…})) のように、中の値を1つずつ写してください";
        String others = "写せるのは、アプリのクラスかレコードのオブジェクトです(JDK のクラスを継承したものは写せません)";
        Supplier<String> lambda = () -> "a";
        return Stream.of(
                Arguments.of(Optional.of(STOCK), "java.util.Optional は、copy で写せません。" + optional),
                Arguments.of(Optional.empty(), optional),
                Arguments.of(new ArrayList<>(), items),
                Arguments.of(new Names(), items),
                Arguments.of(new Stock[] { STOCK }, "CopyTest$Stock[] は、copy で写せません。" + items),
                Arguments.of(Stream.of(STOCK), optional),
                Arguments.of(CompletableFuture.completedFuture(STOCK), "proceed().thenApply(each => copy(each, {…}))"),
                Arguments.of(new IllegalStateException("a"), others),
                Arguments.of(new Target$HibernateProxy(), "Java.type(\"org.hibernate.Hibernate\").unproxy(値)"),
                Arguments.of(Map.of(), others),
                Arguments.of(BigDecimal.ONE, "java.math.BigDecimal は、copy で写せません。" + others),
                Arguments.of(Status.ACTIVE, others),
                Arguments.of(lambda, others),
                Arguments.of(Proxy.newProxyInstance(CopyTest.class.getClassLoader(), new Class<?>[] { Runnable.class },
                        (_, _, _) -> null), others));
    }

    @ParameterizedTest
    @MethodSource
    void 写せない値(Object value, String message) {
        assertMisuse("copy(arg0, {})", value, message);
    }

    /** Hibernate のバイトコード拡張で、項目の遅延読込みをするエンティティ。 */
    @SuppressWarnings("unused")
    static class Enhanced {

        private @Nullable String memo;

        private int quantity = 1;

        private @Nullable String detail;

        private transient @Nullable Object $$_hibernate_attributeInterceptor = new Object();
    }

    /** 読み込んでいない項目の null を、本物の値として写さない。 */
    @Test
    void 読み込んでいないかもしれない項目は値を書かせる() {
        Enhanced entity = new Enhanced();
        assertMisuse("copy(arg0, {quantity: 2})", entity,
                "まだ読み込んでいないかもしれない項目があるので写せません(memo、detail)。これらの値も書いてください");
        assertThat(eval("copy(arg0, {memo: null, detail: null})", entity)).isInstanceOfSatisfying(Enhanced.class, copy -> {
            assertThat(copy.memo).isNull();
            assertThat(copy.quantity).isEqualTo(1);
        });
        entity.memo = "a";
        entity.detail = "b";
        assertThat(eval("copy(arg0, {quantity: 2})", entity)).extracting("memo", "quantity").containsExactly("a", 2);
    }
}
