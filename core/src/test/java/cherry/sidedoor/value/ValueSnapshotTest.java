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

package cherry.sidedoor.value;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.sql.SQLException;
import java.time.format.DateTimeParseException;
import java.util.AbstractList;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.function.IntFunction;
import java.util.stream.IntStream;
import java.util.stream.Stream;

import org.aopalliance.intercept.MethodInterceptor;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.aop.framework.ProxyFactory;
import org.springframework.util.LinkedCaseInsensitiveMap;

import cherry.sidedoor.record.CallRecord;
import cherry.sidedoor.record.CallRecorder;
import cherry.sidedoor.record.CallRecording;
import cherry.sidedoor.record.CallTarget;
import cherry.sidedoor.record.RequestRecording;
import cherry.sidedoor.value.ValueSnapshot.Entries;
import cherry.sidedoor.value.ValueSnapshot.Entry;
import cherry.sidedoor.value.ValueSnapshot.Fields;
import cherry.sidedoor.value.ValueSnapshot.Items;
import cherry.sidedoor.value.ValueSnapshot.Null;
import cherry.sidedoor.value.ValueSnapshot.Omitted;
import cherry.sidedoor.value.ValueSnapshot.Scalar;

/** 戻り値と引数の写し。アプリやフレームワークのクラスのメソッドは、1つも呼ばない。 */
@SuppressWarnings("UnusedVariable") // 項目は写しだけが読む。
class ValueSnapshotTest {

    /** どのメソッドを呼んでも失敗する、アプリのクラス。 */
    static class Node {

        private final String name;

        private final @Nullable Object content;

        private @Nullable Node next;

        Node(String name, @Nullable Object content) {
            this.name = name;
            this.content = content;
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

    /** 遅延読込みのコレクションの代わり。 */
    static class LazyList extends AbstractList<String> {

        @Override
        public String get(int index) {
            throw new AssertionError("get が呼ばれました");
        }

        @Override
        public int size() {
            throw new AssertionError("size が呼ばれました");
        }
    }

    private static Map<String, ValueSnapshot> fields(Object value) {
        assertThat(ValueSnapshot.of(value)).isInstanceOf(Fields.class);
        return ((Fields) ValueSnapshot.of(value)).values();
    }

    @Test
    void オブジェクトは項目を直に読んで写し後から変わっても影響されない() {
        List<Integer> numbers = new ArrayList<>(List.of(1, 2));
        ValueSnapshot snapshot = ValueSnapshot.of(new Node("a", numbers));
        numbers.add(3);
        assertThat(snapshot).isInstanceOfSatisfying(Fields.class, fields -> {
            assertThat(fields.type()).isEqualTo(Node.class);
            assertThat(fields.values()).containsExactly(Map.entry("name", new Scalar(String.class, "a")),
                    Map.entry("content", new Items("List",
                            List.of(new Scalar(Integer.class, "1"), new Scalar(Integer.class, "2")))),
                    Map.entry("next", new Null()));
        });
    }

    @Test
    void バイト列はまとめて1つの値とし後から変わっても影響されない() {
        byte[] bytes = { 1, -2 };
        ValueSnapshot snapshot = ValueSnapshot.of(bytes);
        bytes[0] = 9;
        assertThat(snapshot).isEqualTo(new Scalar(byte[].class, "Af4=")).isNotEqualTo(ValueSnapshot.of(bytes));
        assertThat(ValueSnapshot.of(new byte[7_500])).isInstanceOf(Scalar.class);
    }

    /** {@code JdbcTemplate#queryForMap} などが返す。 */
    @Test
    void 大文字と小文字を区別しないMapも標準のMapと同じように読む() {
        LinkedCaseInsensitiveMap<Object> row = new LinkedCaseInsensitiveMap<>();
        row.put("ORDER_NO", "A-1");
        assertThat(ValueSnapshot.of(row)).isInstanceOfSatisfying(Entries.class,
                entries -> assertThat(entries.entries()).containsExactly(
                        new Entry(new Scalar(String.class, "ORDER_NO"), new Scalar(String.class, "A-1"))));
        assertThat(ValueSummary.of(row, SecretMask.NONE, SecretMask.Scope.SHAPE))
                .isEqualTo(new ValueSummary("{\"ORDER_NO\"=\"A-1\"}", false));
        assertThat(ValueSummary.of(new LinkedCaseInsensitiveMap<>(), SecretMask.NONE, SecretMask.Scope.SHAPE).absent())
                .isTrue();
    }

    static Stream<Arguments> unreadable() {
        return Stream.of(
                Arguments.of(new LazyList(), "LazyList"),
                Arguments.of(Collections.unmodifiableList(new LazyList()), "UnmodifiableList"),
                Arguments.of(new ByteArrayInputStream(new byte[0]), "ByteArrayInputStream"),
                Arguments.of((Runnable) () -> {
                }, "Runnable(ラムダ式)"),
                Arguments.of("a".repeat(10_001), "String(10001文字)"),
                Arguments.of(new byte[7_501], "byte[](7501件)"),
                Arguments.of(new int[1_001], "int[](1001件)"),
                Arguments.of(IntStream.range(0, 1_001).boxed().toList(), "List(1001件)"));
    }

    @ParameterizedTest
    @MethodSource("unreadable")
    void 写せないものは項目ならその項目だけ並びの中なら並びの全体を写さない(Object value, String reason) {
        Omitted omitted = new Omitted(reason);
        assertThat(ValueSnapshot.of(value)).isEqualTo(omitted);
        assertThat(fields(new Node("a", value))).containsEntry("name", new Scalar(String.class, "a"))
                .containsEntry("content", omitted);
        assertThat(ValueSnapshot.of(List.of(1, value))).isEqualTo(omitted);
        assertThat(ValueSnapshot.of(Optional.of(value))).isEqualTo(omitted);
        assertThat(ValueSnapshot.of(Map.of("key", value))).isEqualTo(omitted);
        assertThat(fields(new Node("a", new Object[] { value }))).containsEntry("content", omitted);
    }

    @Test
    void 循環した参照と深すぎる入れ子はその項目を写さない() {
        Node node = new Node("a", null);
        node.next = node;
        assertThat(fields(node)).containsEntry("next", new Omitted("循環した参照"));

        Node inner = new Node("inner", null);
        ValueSnapshot twice = ValueSnapshot.of(List.of(inner, inner));
        assertThat(twice).isInstanceOfSatisfying(Items.class, items -> assertThat(items.items()).hasSize(2));

        Object deep = 1;
        for (int i = 0; i < 11; i++) {
            deep = List.of(deep);
        }
        assertThat(ValueSnapshot.of(deep)).isEqualTo(new Omitted("入れ子が深すぎます"));
    }

    static class Base {

        private final String name;

        Base(String name) {
            this.name = name;
        }
    }

    static class Derived extends Base {

        private final String name = "子";

        Derived() {
            super("親");
        }
    }

    static class AppDate extends java.util.Date {

        private static final long serialVersionUID = 1L;
    }

    @Test
    void 読めない値や同じ名前の項目があることを黙って落とさない() {
        assertThat(fields(new Derived())).containsExactly(Map.entry("name", new Scalar(String.class, "子")),
                Map.entry("(親クラスの)name", new Omitted("同じ名前の項目があります")));
        assertThat(ValueSnapshot.of(new AppDate())).isEqualTo(new Omitted("AppDate"));
        assertThat(ValueSnapshot.of(Locale.of("no", "NO", "NY"))).isEqualTo(new Omitted("Locale"));
    }

    @Test
    void 大きすぎる項目があってもほかの項目は写す() {
        List<Integer> half = IntStream.range(0, 600).boxed().toList();
        Node node = new Node("a", List.of(half, half));
        assertThat(new SnapshotReader(SecretMask.NONE, 2_000).read(node, SecretMask.Scope.SHAPE)).isInstanceOfSatisfying(Fields.class,
                fields -> assertThat(fields.values()).containsEntry("content", new Omitted("大きすぎます"))
                        .containsEntry("name", new Scalar(String.class, "a")).containsEntry("next", new Null()));
        // 写さない項目を調べる手間も抑える。
        assertThat(new SnapshotReader(SecretMask.NONE, 2_000).read(Stream.generate(() -> node).limit(30).toList(), SecretMask.Scope.SHAPE))
                .isEqualTo(new Omitted("大きすぎます"));
    }

    @Test
    void 例外はメッセージのほかの内容を写す() {
        assertThat(ValueSnapshot.ofThrown(new SQLException("だめ", "23505", 1062, new IOException())))
                .isInstanceOfSatisfying(Fields.class, fields -> assertThat(fields.values()).containsOnly(
                        Map.entry("cause", new Scalar(IOException.class, "")),
                        Map.entry("SQLState", new Scalar(String.class, "23505")),
                        Map.entry("errorCode", new Scalar(Integer.class, "1062"))));
        assertThat(ValueSnapshot.ofThrown(new DateTimeParseException("だめ", "x", 1))).isInstanceOfSatisfying(
                Fields.class, fields -> assertThat(fields.values()).containsOnly(Map.entry("cause", new Null()),
                        Map.entry("parsedString", new Omitted("String")), Map.entry("errorIndex", new Omitted("int"))));
    }

    @Test
    void 上限を超える値は全体を写さない() {
        List<Node> nodes = Stream.generate(() -> new Node("a", null)).limit(10).toList();
        assertThat(new SnapshotReader(SecretMask.NONE, 41).read(nodes, SecretMask.Scope.SHAPE)).isInstanceOf(Items.class);
        assertThat(new SnapshotReader(SecretMask.NONE, 40).read(nodes, SecretMask.Scope.SHAPE)).isEqualTo(new Omitted("大きすぎます"));
        assertThat(new SnapshotReader(SecretMask.NONE, 4).read("a".repeat(127), SecretMask.Scope.SHAPE)).isInstanceOf(Scalar.class);
        assertThat(new SnapshotReader(SecretMask.NONE, 4).read("a".repeat(128), SecretMask.Scope.SHAPE)).isEqualTo(new Omitted("大きすぎます"));
    }

    @Test
    void リクエストの全体でも上限があり呼出しの記録は続ける() {
        CallRecorder recorder = new CallRecorder();
        RequestRecording recording = recorder.start("GET /");
        List<Integer> numbers = IntStream.range(0, 999).boxed().toList();
        for (int i = 0; i < 21; i++) {
            CallRecording call = recording.start(new CallTarget("a.B", "c()"), "a.B.c", false, false, null, new Object[0]);
            assertThat(call).isNotNull();
            call.returned(i == 20 ? 1 : numbers);
        }
        recorder.finish(recording, 200);
        List<CallRecord> calls = recorder.records().getFirst().calls();
        assertThat(calls.get(19).snapshot()).isInstanceOf(Items.class);
        // 写しがなくても、中身が同じかどうかは比べられる。
        assertThat(calls.get(20).snapshot()).isInstanceOfSatisfying(Omitted.class, omitted -> {
            assertThat(omitted.reason()).isEqualTo("大きすぎます");
            assertThat(omitted.digest()).isEqualTo(ValueDigest.of(ValueSnapshot.of(1)));
        });
        assertThat(calls.get(20).result()).isEqualTo(new ValueSummary("1", false));
    }

    @Test
    void 引数は1つの値とオブジェクトが直に持つ1つの値だけを写し戻り値がなければ結果を写さない() {
        CallRecorder recorder = new CallRecorder();
        RequestRecording recording = recorder.start("GET /");
        CallRecording call = recording.start(new CallTarget("a.B", "c()"), "a.B.c", true, false,
                null, new @Nullable Object[] { 1L, null, new ArrayList<>(), new Node("a", null), "a".repeat(10_001) });
        assertThat(call).isNotNull();
        call.returned(null);
        recorder.finish(recording, 200);
        CallRecord record = recorder.records().getFirst().calls().getFirst();
        Map<String, ValueSnapshot> values = new LinkedHashMap<>();
        values.put("name", new Scalar(String.class, "a"));
        values.put("content", new Null());
        values.put("next", new Null());
        assertThat(record.argumentValues()).containsExactly(new Scalar(Long.class, "1"), new Null(),
                new Omitted("ArrayList"), new Fields(Node.class, values), new Omitted("String(10001文字)"));
        assertThat(record.snapshot()).isNull();
    }

    private static ValueSnapshot argument(@Nullable Object value) {
        return new SnapshotReader(SecretMask.NONE, Integer.MAX_VALUE).readArgument(value, SecretMask.Scope.SHAPE);
    }

    @Test
    void 引数のオブジェクトの項目は中をたどらず呼び出した時点の値を残す() {
        Node node = new Node("a", null);
        node.next = new Node("内側", null);
        ValueSnapshot snapshot = argument(node);
        node.next = null;
        assertThat(snapshot).isInstanceOfSatisfying(Fields.class, fields -> assertThat(fields.values()).containsExactly(
                Map.entry("name", new Scalar(String.class, "a")), Map.entry("content", new Null()),
                Map.entry("next", new Omitted("Node"))));

        assertThat(argument(new Node("a", List.of(1)))).isInstanceOfSatisfying(Fields.class,
                fields -> assertThat(fields.values()).containsEntry("content", new Omitted("List12")));
        assertThat(argument(new Node("a", "a".repeat(10_001)))).isInstanceOfSatisfying(Fields.class,
                fields -> assertThat(fields.values()).containsEntry("name", new Scalar(String.class, "a"))
                        .containsEntry("content", new Omitted("String(10001文字)")));
        assertThat(argument(new Derived())).isInstanceOfSatisfying(Fields.class, fields -> {
            assertThat(fields.isHiding("name")).isTrue();
            assertThat(fields.isHiding("ほか")).isFalse();
        });
    }

    static class AppProperties extends HashMap<String, String> {

        private static final long serialVersionUID = 1L;

        private final String name = "a";
    }

    static Stream<Arguments> notObjects() {
        ProxyFactory factory = new ProxyFactory(new Base("a"));
        factory.setProxyTargetClass(true);
        return Stream.of(
                Arguments.of(factory.getProxy(), "Base(プロキシ)"),
                Arguments.of(new ProxyFactory(Runnable.class, (MethodInterceptor) _ -> null).getProxy(),
                        "Runnable(プロキシ)"),
                Arguments.of((Runnable) () -> {
                }, "Runnable(ラムダ式)"),
                Arguments.of(List.of(new Node("a", null)), "List12"),
                Arguments.of(new LazyList(), "LazyList"),
                Arguments.of(Map.of("a", 1), "Map1"),
                Arguments.of(new AppProperties(), "AppProperties"),
                Arguments.of(Optional.of(new Node("a", null)), "Optional"),
                Arguments.of(new Node[] { new Node("a", null) }, "Node[]"),
                Arguments.of(new ByteArrayInputStream(new byte[0]), "ByteArrayInputStream"),
                Arguments.of(new Object(), "Object"),
                Arguments.of(new AppDate(), "AppDate"));
    }

    @ParameterizedTest
    @MethodSource("notObjects")
    void オブジェクトでない引数は写さない(Object value, String reason) {
        assertThat(argument(value)).isEqualTo(new Omitted(reason));
    }

    /** Hibernate のバイトコード拡張で、読み込んでいない項目があるエンティティの形。 */
    static class Enhanced {

        private final Long id = 1L;

        private final @Nullable String memo = null;

        private final int quantity = 0;

        private final transient @Nullable Object $$_hibernate_attributeInterceptor;

        Enhanced(@Nullable Object interceptor) {
            this.$$_hibernate_attributeInterceptor = interceptor;
        }
    }

    @Test
    void 引数の読み込んでいないかもしれない項目は値とみなさない() {
        Omitted unloaded = new Omitted("読み込んでいない可能性があります");
        assertThat(argument(new Enhanced(new Object()))).isInstanceOfSatisfying(Fields.class,
                fields -> assertThat(fields.values()).containsExactly(Map.entry("id", new Scalar(Long.class, "1")),
                        Map.entry("memo", unloaded), Map.entry("quantity", unloaded)));
        assertThat(argument(new Enhanced(null))).isInstanceOfSatisfying(Fields.class,
                fields -> assertThat(fields.values()).containsExactly(Map.entry("id", new Scalar(Long.class, "1")),
                        Map.entry("memo", new Null()), Map.entry("quantity", new Scalar(Integer.class, "0"))));
    }

    record Memo(String first, String second, String third, String fourth) {
    }

    /** 引数と戻り値を渡して呼び、その記録を得る。 */
    private static List<CallRecord> record(int count, IntFunction<Object> argument, IntFunction<Object> result) {
        CallRecorder recorder = new CallRecorder();
        RequestRecording recording = recorder.start("GET /");
        for (int i = 0; i < count; i++) {
            CallRecording call = recording.start(new CallTarget("a.B", "c(int)"), "a.B.c", false, false,
                    null, new Object[] { argument.apply(i) });
            assertThat(call).isNotNull();
            call.returned(result.apply(i));
        }
        recorder.finish(recording, 200);
        return recorder.records().getFirst().calls();
    }

    @Test
    void 大きすぎる引数は全体を写さない() {
        String text = "a".repeat(10_000);
        Memo large = new Memo(text, text, text, text);
        List<CallRecord> calls = record(2, i -> i == 0 ? large : new Memo(text, text, text, ""), _ -> large);
        assertThat(calls.get(0).argumentValues()).containsExactly(new Omitted("大きすぎます"));
        assertThat(calls.get(1).argumentValues().getFirst()).isInstanceOf(Fields.class);
        // 戻り値の上限は、もっと大きい。
        assertThat(calls.get(0).snapshot()).isInstanceOf(Fields.class);
    }

    @Test
    void 引数と戻り値の写しの上限はリクエストの全体でも別々に数える() {
        String text = "a".repeat(10_000);
        List<Integer> numbers = IntStream.range(0, 999).boxed().toList();
        List<CallRecord> calls = record(25, _ -> new Memo(text, text, text, ""), _ -> numbers);
        // 1つの引数は 941、1つの戻り値は 1,000 で、どちらも 20,000 まで。
        assertThat(calls).extracting(call -> call.argumentValues().getFirst() instanceof Fields)
                .containsExactlyElementsOf(IntStream.range(0, 25).mapToObj(i -> i < 21).toList());
        assertThat(calls).extracting(call -> call.snapshot() instanceof Items)
                .containsExactlyElementsOf(IntStream.range(0, 25).mapToObj(i -> i < 20).toList());
    }

    @Test
    void どんな値でも例外を投げない() {
        Map<Object, Object> self = new HashMap<>();
        self.put("self", self);
        assertThat(ValueSnapshot.of(self)).isEqualTo(new Omitted("循環した参照"));
        List<Integer> changing = new ArrayList<>(List.of(1)) {

            private static final long serialVersionUID = 1L;
        };
        assertThat(ValueSnapshot.of(changing)).isInstanceOf(Omitted.class);
    }
}
