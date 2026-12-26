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

import java.time.Instant;
import java.util.AbstractList;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.IntStream;
import java.util.stream.Stream;

import org.aopalliance.intercept.MethodInterceptor;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.springframework.aop.framework.ProxyFactory;

import cherry.sidedoor.value.ValueSnapshot.Omitted;

/** 写しを残せない値の、中身が同じかどうかを比べるための目印。 */
@SuppressWarnings("UnusedVariable") // 項目は写しだけが読む。
class ValueDigestTest {

    /** 触れれば読込みが起きる、遅延読込みのコレクションの代わり。 */
    static class LazyList extends AbstractList<Object> {

        @Override
        public Object get(int index) {
            throw new AssertionError("get が呼ばれました");
        }

        @Override
        public int size() {
            throw new AssertionError("size が呼ばれました");
        }
    }

    record Row(Object id, @Nullable Object value) {

        @Override
        public Object id() {
            throw new AssertionError("取得メソッドが呼ばれました");
        }
    }

    private static List<Row> rows(int count, @Nullable Object value) {
        return IntStream.range(0, count).mapToObj(i -> new Row(i, value)).toList();
    }

    private static ValueSnapshot captured(ValueCapture capture, @Nullable Object value) {
        return capture.result("a.B", "c()", value).snapshot();
    }

    private static ValueSnapshot captured(@Nullable Object value) {
        return captured(new ValueCapture(SecretMask.NONE), value);
    }

    private static @Nullable ValueDigest digest(@Nullable Object value) {
        return ValueDigest.of(captured(value));
    }

    /** 片方だけに写しがあっても比べられるよう、写しから作っても同じものになる。 */
    @Test
    void 写しを捨てても写しから作ったものと同じ目印が残る() {
        Map<String, Object> map = new LinkedHashMap<>(Map.of("a", Optional.of(1), "b", OptionalInt.of(2)));
        for (Object value : Arrays.asList(rows(1_200, map), "あ".repeat(10_001), new byte[7_501],
                new Row("a", rows(1_200, null)), rows(700, List.of(1, 2)))) {
            assertThat(captured(value).toString()).contains("Omitted");
            assertThat(digest(value)).isNotNull().isEqualTo(ValueDigest.of(SnapshotReader
                    .forDigest(SecretMask.NONE, 1_000_000, Set.of()).read(value, SecretMask.Scope.SHAPE)));
        }
    }

    @Test
    void 集合とマップの順は見ず並びの順は見る() {
        assertThat(digest(new LinkedHashSet<>(List.of(1, 2)))).isEqualTo(digest(new LinkedHashSet<>(List.of(2, 1))));
        assertThat(digest(List.of(1, 2))).isNotEqualTo(digest(List.of(2, 1)));
        Map<String, Integer> reversed = new LinkedHashMap<>();
        reversed.put("b", 2);
        reversed.put("a", 1);
        assertThat(digest(new LinkedHashMap<>(Map.of("a", 1, "b", 2)))).isEqualTo(digest(reversed));
        assertThat(digest(Map.of("a", 2, "b", 1))).isNotEqualTo(digest(reversed));
    }

    @Test
    void 中身を見られない部分があれば作らない() {
        for (Object value : List.of(new LazyList(), Collections.unmodifiableList(new LazyList()), Stream.of(1),
                rows(1_200, new LazyList()), new Row("a", new LazyList()))) {
            assertThat(digest(value)).isNull();
        }
    }

    /** エンティティの多くは、遅延読込みの関連を持つ。それだけで、大きな一覧を比べられなくならないようにする。 */
    @Test
    void 遅延読込みの関連は場所だけを見る() {
        Object proxy = new ProxyFactory(Runnable.class, (MethodInterceptor) _ -> null).getProxy();
        ValueDigest base = digest(rows(1_200, proxy));
        assertThat(base).isNotNull();
        assertThat(base.differsFrom(base)).isFalse();
        List<Row> changed = new ArrayList<>(rows(1_200, proxy));
        changed.set(1_199, new Row(0, proxy));
        assertThat(base.differsFrom(digest(changed))).isTrue();
        // 読み込んだものがあれば、中身が違うのか、読み込んだだけなのかが分からない。
        changed = new ArrayList<>(rows(1_200, proxy));
        changed.set(1_199, new Row(1_199, List.of()));
        assertThat(base).isNotEqualTo(digest(changed));
        assertThat(base.differsFrom(digest(changed))).isFalse();
    }

    @Test
    void 毎回変わりそうな値だけの違いが分かる() {
        ValueDigest base = digest(rows(1_200, Instant.EPOCH));
        assertThat(base).isNotNull();
        assertThat(base.variesFrom(digest(rows(1_200, Instant.MAX)))).isTrue();
        assertThat(base.variesFrom(base)).isFalse();
        assertThat(base.variesFrom(digest(rows(1_201, Instant.EPOCH)))).isFalse();
    }

    /** 並びの要素を隠したときは、写しも印も残さないので、目印がなければ比べられない。 */
    @Test
    void 隠した要素のある並びも値を残さずに比べられる() {
        ValueCapture capture = new ValueCapture(new SecretMask(SecretMask.DEFAULT_NAMES));
        ValueSnapshot base = captured(capture, List.of("{noop}open", 1));
        assertThat(base).isInstanceOfSatisfying(Omitted.class, omitted -> {
            assertThat(omitted.isSecret()).isTrue();
            assertThat(omitted.mark()).isNull();
        });
        assertThat(ValueDifferences.of(base, captured(capture, List.of("{noop}open", 1))).isCertain()).isFalse();
        ValueDifferences differences = ValueDifferences.of(base, captured(capture, List.of("{noop}close", 1)));
        assertThat(differences.places()).singleElement()
                .satisfies(place -> assertThat(place.base()).matches("\\*\\*\\*\\([0-9a-f]{6}\\)"));
        assertThat(differences.isOnlyVolatile()).isTrue();
        assertThat(ValueDifferences.unknown(base, base)).isNull();
    }

    /** スクリプトには書けないが、文字列では比べられる。 */
    @Test
    void 写せない標準のクラスも1つの値なら比べられる() {
        assertThat(digest(new Row(1, new AtomicInteger(1)))).isNotNull()
                .isEqualTo(digest(new Row(1, new AtomicInteger(1))))
                .isNotEqualTo(digest(new Row(1, new AtomicInteger(2))));
        assertThat(digest(new StringBuilder("ab").reverse())).isNotNull()
                .isNotEqualTo(digest(new StringBuilder("ac").reverse()));
    }

    /** 大きな値を返す処理が、記録のために遅くならないようにする。 */
    @Test
    void 調べる量には上限があり使い切っても小さな値は比べられる() {
        assertThat(digest(IntStream.range(0, 49_000).boxed().toList())).isNotNull();
        assertThat(digest(IntStream.range(0, 51_000).boxed().toList())).isNull();
        ValueCapture capture = new ValueCapture(SecretMask.NONE);
        List<Integer> numbers = IntStream.range(0, 30_000).boxed().toList();
        assertThat(IntStream.range(0, 5).mapToObj(_ -> ValueDigest.of(captured(capture, numbers)) != null))
                .containsExactly(true, true, true, false, false);
        IntStream.range(0, 25).forEach(_ -> captured(capture, numbers.subList(0, 999)));
        assertThat(captured(capture, "a")).isInstanceOf(Omitted.class);
        assertThat(ValueDigest.of(captured(capture, "a"))).isEqualTo(digest("a"));
    }
}
