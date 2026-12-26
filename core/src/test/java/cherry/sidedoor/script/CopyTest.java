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
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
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

    static class Member extends Base {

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
        }
    }

    /** 引数のないコンストラクタがない。 */
    static class Token {

        private final String value;

        private final int uses;

        Token(String value, int uses) {
            this.value = value.strip();
            this.uses = uses;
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

    @Test
    void 引数のないコンストラクタがなければコンストラクタを動かさずに写す() {
        assertThat(eval("copy(arg0, {value: ' b '})", new Token("a", 5)))
                .isInstanceOfSatisfying(Token.class, copy -> {
                    assertThat(copy.value).isEqualTo(" b ");
                    assertThat(copy.uses).isEqualTo(5);
                });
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

    @Test
    void proceedの結果はOptionalや並びの中のものも写せる() {
        Stock empty = new Stock("P1", null, new BigDecimal("12.30"), 0, List.of("a"));
        // 変える所がなくても、元の処理の結果そのものではない。
        assertThat(proceed("copy(proceed(), {})", STOCK)).isEqualTo(new ScriptResult(STOCK, false, false));
        assertThat(proceed("copy(proceed(), {quantity: 0})", STOCK).value()).isEqualTo(empty);

        String optional = "proceed().map(each => copy(each, {quantity: 0}))";
        assertThat(proceed(optional, Optional.of(STOCK)).value()).isEqualTo(Optional.of(empty));
        assertThat(proceed(optional, Optional.empty()).value()).isEqualTo(Optional.empty());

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
            copy(null, {})                          | copy に渡した値が null です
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
        String others = "アプリのクラスかレコードのオブジェクトを渡してください";
        Supplier<String> lambda = () -> "a";
        return Stream.of(
                Arguments.of(Optional.of(STOCK), "java.util.Optional は、copy で写せません(" + optional),
                Arguments.of(Optional.empty(), optional),
                Arguments.of(new ArrayList<>(), items),
                Arguments.of(new Names(), items),
                Arguments.of(new Stock[] { STOCK }, "CopyTest$Stock[] は、copy で写せません(" + items),
                Arguments.of(new Target$HibernateProxy(), "Java.type(\"org.hibernate.Hibernate\").unproxy(値)"),
                Arguments.of(Map.of(), others),
                Arguments.of(BigDecimal.ONE, "java.math.BigDecimal は、copy で写せません(" + others),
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

        private transient @Nullable Object $$_hibernate_attributeInterceptor = new Object();
    }

    /** 読み込んでいない項目の null を、本物の値として写さない。 */
    @Test
    void 読み込んでいないかもしれない項目は値を書かせる() {
        Enhanced entity = new Enhanced();
        assertMisuse("copy(arg0, {quantity: 2})", entity, "項目 memo は、まだ読み込んでいないかもしれないので写せません。{memo: …} と");
        assertThat(eval("copy(arg0, {memo: null})", entity)).isInstanceOfSatisfying(Enhanced.class, copy -> {
            assertThat(copy.memo).isNull();
            assertThat(copy.quantity).isEqualTo(1);
        });
        entity.memo = "a";
        assertThat(eval("copy(arg0, {quantity: 2})", entity)).extracting("memo", "quantity").containsExactly("a", 2);
    }
}
