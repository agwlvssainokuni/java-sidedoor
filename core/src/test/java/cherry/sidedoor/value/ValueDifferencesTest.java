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

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.IntStream;
import java.util.stream.Stream;

import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import cherry.sidedoor.value.ValueDifferences.Place;
import cherry.sidedoor.value.ValueSnapshot.Fields;
import cherry.sidedoor.value.ValueSnapshot.Null;
import cherry.sidedoor.value.ValueSnapshot.Omitted;

/** 2つの戻り値の、違う場所。 */
class ValueDifferencesTest {

    private record Address(String city) {
    }

    private record Customer(String name, @Nullable Address address) {
    }

    private record Cart(String id, Collection<?> lines) {
    }

    private record Line(String item, Object stock) {
    }

    private static Place place(String path, @Nullable String base, @Nullable String target) {
        return new Place(path, base, target);
    }

    private static List<Line> lines(int count, int lastStock) {
        return IntStream.range(0, count).mapToObj(i -> new Line("i" + i, i == count - 1 ? lastStock : 5)).toList();
    }

    private static Map<Object, Object> map(Object... entries) {
        Map<Object, Object> map = new LinkedHashMap<>();
        for (int i = 0; i < entries.length; i += 2) {
            map.put(entries[i], entries[i + 1]);
        }
        return map;
    }

    static Stream<Arguments> 違う場所() {
        String prefix = "あ".repeat(120);
        return Stream.of(
                arguments("内側のオブジェクト", new Customer("bob", new Address("東京")), new Customer("bob", new Address("大阪")),
                        place("address.city", "\"東京\"", "\"大阪\"")),
                arguments("片方だけ null", new Customer("bob", null), new Customer("bob", new Address("大阪")),
                        place("address", "null", "Address")),
                arguments("項目の並び", new Cart("c", lines(1, 5)), new Cart("c", lines(1, 0)),
                        place("lines[0].stock", "5", "0")),
                arguments("後ろのほうの要素", lines(12, 5), lines(12, 0), place("[11].stock", "5", "0")),
                arguments("要素の数", lines(1, 5), lines(2, 5), place("[1]", null, "Line")),
                arguments("長い文字列の後ろのほう", prefix + "OK", prefix + "NG",
                        place("", "\"…" + "あ".repeat(30) + "OK\"", "\"…" + "あ".repeat(30) + "NG\"")),
                arguments("Optional の中", Optional.of(new Address("東京")), Optional.of(new Address("大阪")),
                        place("city", "\"東京\"", "\"大阪\"")),
                arguments("マップの値", map("a", 1, "b", 2), map("b", 3, "a", 1), place("[\"b\"]", "2", "3")),
                arguments("マップのキーの有無", map("a", 1), map("a", 1, "b", List.of(1)), place("[\"b\"]", null, "List(1件)")),
                arguments("マップのキー", new Cart("c", List.of(map("a", 1))), new Cart("c", List.of(map("b", 1))),
                        place("lines[0] のキー", "\"a\"", "\"b\"")),
                arguments("集合の要素", new LinkedHashSet<>(List.of(1, 2, 3)), new LinkedHashSet<>(List.of(3, 1, 4)),
                        place("[]", "2", "4")),
                arguments("型だけ", new Line("a", 1), new Line("a", 1L), place("stock", "1(Integer)", "1(Long)")),
                arguments("内側のクラス", new Line("a", new Address("x")), new Line("a", new Customer("x", null)),
                        place("stock", "Address", "Customer")),
                arguments("順だけが違う集合", new LinkedHashSet<>(List.of(1, 2)), new LinkedHashSet<>(List.of(2, 1))),
                arguments("同じ値", lines(12, 5), new ArrayList<>(lines(12, 5))));
    }

    private static Arguments arguments(String name, Object base, Object target, Place... expected) {
        return Arguments.argumentSet(name, base, target, List.of(expected));
    }

    @ParameterizedTest
    @MethodSource("違う場所")
    void 違う場所を内側までたどって示す(Object base, Object target, List<Place> expected) {
        ValueDifferences differences = ValueDifferences.of(ValueSnapshot.of(base), ValueSnapshot.of(target));
        assertThat(differences.places()).containsExactlyElementsOf(expected);
        assertThat(differences.isCertain()).isEqualTo(!expected.isEmpty());
    }

    /** 大きさの上限は、それまでに写した量にもよるので、同じ値でも、片方だけを写せないことがある。 */
    @Test
    void 写せなかったものは違うとは言い切れない() {
        ValueSnapshot value = ValueSnapshot.of(new Address("東京"));
        ValueSnapshot tooLarge = new Omitted("大きすぎます");
        for (ValueDifferences differences : List.of(ValueDifferences.of(tooLarge, value),
                ValueDifferences.of(value, tooLarge), ValueDifferences.of(tooLarge, new Omitted("PersistentBag")),
                ValueDifferences.of(new Fields(Customer.class, Map.of("address", tooLarge)),
                        new Fields(Customer.class, Map.of("address", value))),
                ValueDifferences.of(null, value), ValueDifferences.of(value, null))) {
            assertThat(differences.isCertain()).isFalse();
            assertThat(differences.places()).isEmpty();
        }
    }

    /** 違いが見つからないことと、分からないことを区別する。 */
    @Test
    void 比べられない部分の場所と理由を示す() {
        ValueSnapshot known = ValueSnapshot.of(new Address("東京"));
        assertThat(ValueDifferences.unknown(known, known)).isNull();
        assertThat(ValueDifferences.unknown(null, null)).isNull();
        ValueSnapshot stream = ValueSnapshot.of(Stream.of(1));
        assertThat(ValueDifferences.unknown(stream, stream)).isEqualTo("Head");
        assertThat(ValueDifferences.unknown(known, stream)).isEqualTo("Head");
        assertThat(ValueDifferences.unknown(
                ValueSnapshot.of(map("a", List.of(Optional.of(new Line("i", Stream.of(1)))))), known))
                .isEqualTo("[\"a\"][].stock: Head");
        // 隠した値は、同じ値かどうかが分かる。循環した参照は、つながり方が分かる。
        assertThat(ValueDifferences.unknown(new Omitted(Omitted.SECRET, "***(a1b2c3)"), new Omitted(Omitted.CIRCULAR)))
                .isNull();
    }

    /** 隠した値は、null や空ではなく、同じ値なら印も同じになる。 */
    @Test
    void 隠した値は印で比べる() {
        ValueSnapshot secret = new Omitted(Omitted.SECRET, "***(a1b2c3)");
        ValueSnapshot other = new Omitted(Omitted.SECRET, "***(d4e5f6)");
        assertThat(ValueDifferences.of(secret, other).places())
                .containsExactly(place("", "***(a1b2c3)", "***(d4e5f6)"));
        assertThat(ValueDifferences.of(secret, new Null()).places()).containsExactly(place("", "***(a1b2c3)", "null"));
        assertThat(ValueDifferences.of(secret, new Omitted(Omitted.SECRET, "***(a1b2c3)")).isCertain()).isFalse();
        // 並びの中の値を隠したときは、並びの全体を写さず、印も残さない。
        assertThat(ValueDifferences.of(new Omitted(Omitted.SECRET), ValueSnapshot.of(List.of(1))).isCertain()).isFalse();
    }

    @Test
    void 集合の順は記録のたびに変わっても違いにしない() {
        ValueSnapshot base = new ValueSnapshot.Items("Set", List.of(new Null(), ValueSnapshot.of(1)));
        ValueSnapshot target = new ValueSnapshot.Items("Set", List.of(ValueSnapshot.of(1), new Null()));
        assertThat(ValueDifferences.of(base, target).isCertain()).isFalse();
        assertThat(ValueDifferences.of(base, ValueSnapshot.of(Set.of(1))).places())
                .containsExactly(place("[]", "null", null));
    }
}
