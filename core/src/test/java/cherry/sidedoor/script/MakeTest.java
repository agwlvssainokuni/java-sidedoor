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

import java.lang.ref.WeakReference;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.context.support.StaticApplicationContext;

/** スクリプトの {@code make}。 */
class MakeTest {

    private final ScriptEvaluator evaluator = new ScriptEvaluator(new StaticApplicationContext(),
            getClass().getClassLoader());

    enum Status {

        ACTIVE
    }

    sealed interface Result {

        record Created(Member member, @Nullable Integer rank, int count) implements Result {
        }

        record Rejected(String reason) implements Result {

            public Rejected {
                if (reason.isEmpty()) {
                    throw new IllegalArgumentException("理由がありません");
                }
            }
        }
    }

    record Email(String value) {
    }

    abstract static class Base {

        private @Nullable Long id;

        @SuppressWarnings("unused") // 子の同じ名前の項目と取り違えないこと。
        private @Nullable String note;

        @Nullable Long id() {
            return id;
        }

        @Nullable String baseNote() {
            return note;
        }
    }

    /** 項目は文字列で持ち、値を包んだ型で受け渡す、エンティティによくある形。 */
    static class Member extends Base {

        private @Nullable String email;

        private @Nullable LocalDate since;

        private @Nullable Status status;

        private byte @Nullable [] hash;

        private Map<Long, List<BigDecimal>> points = Map.of(0L, List.of());

        private @Nullable String note;

        protected Member() {
            this.note = "初めの値";
        }

        Member(Email email) {
            this.email = email.value();
        }

        Email getEmail() {
            return new Email(String.valueOf(email));
        }
    }

    /** 引数のないコンストラクタがない。 */
    static class Token {

        private final String value;

        private final List<String> log = new ArrayList<>();

        Token(String value) {
            this.value = value.strip();
        }
    }

    private static String name(Class<?> type) {
        return type.getName();
    }

    private @Nullable Object eval(String script, @Nullable Object... args) {
        return evaluator.evaluate(script, args).value();
    }

    @Test
    void 項目の型へ変換して入れ書かない項目は初めの値のままにする() {
        Object made = eval("""
                make("%s", {id: 1, email: "a@example.com", since: "2026-01-02", status: "ACTIVE", hash: "AQI=",
                    points: new Map([[7, ["1.50", 2]]])})""".formatted(name(Member.class)));
        assertThat(made).isInstanceOfSatisfying(Member.class, member -> {
            assertThat(member.id()).isEqualTo(1L);
            assertThat(member.getEmail()).isEqualTo(new Email("a@example.com"));
            assertThat(member.since).isEqualTo("2026-01-02");
            assertThat(member.status).isEqualTo(Status.ACTIVE);
            assertThat(member.hash).containsExactly(1, 2);
            assertThat(member.points).isEqualTo(Map.of(7L, List.of(new BigDecimal("1.50"), new BigDecimal("2"))));
            assertThat(member.note).isEqualTo("初めの値");
        });
    }

    @Test
    void 親と同じ名前の項目は子のほうに入れる() {
        assertThat(eval("make('%s', {note: 'x'})".formatted(name(Member.class))))
                .isInstanceOfSatisfying(Member.class, member -> {
                    assertThat(member.note).isEqualTo("x");
                    assertThat(member.baseNote()).isNull();
                });
    }

    @Test
    void 引数のないコンストラクタがなければコンストラクタを動かさずに作る() {
        assertThat(eval("make('%s', {value: ' a '})".formatted(name(Token.class))))
                .isInstanceOfSatisfying(Token.class, token -> {
                    assertThat(token.value).isEqualTo(" a ");
                    assertThat(token.log).isNull();
                });
    }

    @Test
    void レコードは標準のコンストラクタで作り入れ子にもできる() {
        Object made = eval("make('%s', {member: make('%s', {email: 'a'}), count: 2})"
                .formatted(name(Result.Created.class), name(Member.class)));
        assertThat(made).isInstanceOfSatisfying(Result.Created.class, created -> {
            assertThat(created.member().getEmail()).isEqualTo(new Email("a"));
            assertThat(created.rank()).isNull();
            assertThat(created.count()).isEqualTo(2);
        });
        // 書かない項目は、null か 0 になる。中の値は、項目の型から作れれば make が要らない。
        assertThat(eval("make('%s', {member: null})".formatted(name(Result.Created.class))))
                .isEqualTo(new Result.Created(null, null, 0));
        assertThat(eval("make('%s')".formatted(name(Result.Created.class)))).isEqualTo(new Result.Created(null, null, 0));
    }

    @Test
    void 引数やproceedの値も入れられる() throws Throwable {
        Member member = new Member(new Email("a"));
        assertThat(evaluator.evaluate("make('%s', {member: proceed(), rank: arg0})".formatted(
                name(Result.Created.class)), () -> member, new Object[] { 3 }).value())
                .isEqualTo(new Result.Created(member, 3, 0));
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', textBlock = """
            make()                                               | make("a.b.Customer", {id: 1, name: "bob"}) のように
            make(1, {})                                          | make("a.b.Customer", {id: 1, name: "bob"}) のように
            make('MakeTest$Member', [1])                         | make("a.b.Customer", {id: 1, name: "bob"}) のように
            make('MakeTest$Member', {}, 1)                       | make("a.b.Customer", {id: 1, name: "bob"}) のように
            make('a.b.Missing', {})                              | クラスが見つかりません: a.b.Missing
            make('MakeTest$Result', {})                          | は、make で作れません
            make('MakeTest$Base', {})                            | は、make で作れません
            make('MakeTest$Status', {})                          | は、make で作れません
            make('MakeTest$Member', {mail: 'a'})                 | 項目 mail はありません(id、note、email、
            make('MakeTest$Member', {since: 'きのう'})             | MakeTest$Member の項目 since: java.lang.String の値を
            make('MakeTest$Result$Created', {count: null})       | の項目 count: null は int に変換できません
            make('MakeTest$Result$Rejected', {reason: ''})       | 理由がありません
            make('MakeTest$Member', {note: Java.type('java.lang.Math').max}) | 値にできません: java.lang.Math.max。max() のように
            make('MakeTest$Member', {note: () => 1})             | 対応する Java の値がありません
            make('MakeTest$Member', {note: undefined})           | 項目 note の値が undefined です
            make                                                 | make は関数なので、値にできません
            [make]                                               | make は関数なので、値にできません
            """)
    void 使い方の誤りはスクリプトのエラーになる(String script, String message) {
        String code = script.replace("MakeTest", MakeTest.class.getName());
        assertThatExceptionOfType(ScriptException.class).isThrownBy(() -> eval(code)).withMessageContaining(message)
                .satisfies(e -> assertThat(e.hostException()).isNull());
    }

    /** 前から使われているスクリプトが、同じ名前の変数を持っていてもよい。 */
    @Test
    void スクリプトの中で同じ名前を使える() {
        assertThat(eval("const make = 1; make + 1")).isEqualTo(2);
        assertThat(eval("function make() { return 3 } make()")).isEqualTo(3);
    }

    /** コンテキストに登録した関数が、コンテキストの値を持っていると、評価するたびにメモリが減っていく。 */
    @Test
    void 評価の後は引数も作ったものも残らない() throws InterruptedException {
        List<WeakReference<Object>> references = new ArrayList<>();
        for (int i = 0; i < 5; i++) {
            references.addAll(evaluated());
        }
        Instant deadline = Instant.now().plus(Duration.ofSeconds(20));
        while (references.stream().anyMatch(reference -> reference.get() != null) && Instant.now().isBefore(deadline)) {
            System.gc();
            // 使い終わったコンテキストは、次に評価するときに片付けられる。
            eval("1");
            Thread.sleep(20);
        }
        assertThat(references).allSatisfy(reference -> assertThat(reference.get()).isNull());
    }

    private List<WeakReference<Object>> evaluated() {
        Object argument = new byte[1_000];
        Object made = Optional.ofNullable(eval("make('%s', {member: null, count: args.length})".formatted(
                name(Result.Created.class)), argument)).orElseThrow();
        return List.of(new WeakReference<>(argument), new WeakReference<>(made));
    }
}
