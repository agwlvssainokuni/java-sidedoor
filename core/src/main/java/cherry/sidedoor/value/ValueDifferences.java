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

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Stream;

import org.jspecify.annotations.Nullable;

import cherry.sidedoor.value.ValueSnapshot.Entries;
import cherry.sidedoor.value.ValueSnapshot.Entry;
import cherry.sidedoor.value.ValueSnapshot.Fields;
import cherry.sidedoor.value.ValueSnapshot.Items;
import cherry.sidedoor.value.ValueSnapshot.Omitted;
import cherry.sidedoor.value.ValueSnapshot.OptionalValue;
import cherry.sidedoor.value.ValueSnapshot.Scalar;

/** 2つの戻り値の写しの、違うところ。要約と違い、内側のオブジェクトや、長い並びの後ろのほうも比べる。 */
public final class ValueDifferences {

    /** 違うところを示す文字列の、長さの上限。 */
    private static final int MAX_TEXT = 100;

    /** 長い文字列の途中から示すときに、違うところの前に残す長さ。 */
    private static final int LEADING = 30;

    /**
     * 戻り値の中の、違う場所。
     *
     * @param path {@code customer.address.city} や {@code [11].stock} の形。戻り値そのものなら空
     * @param base 基準の値を短い文字列にしたもの。比べる側にしかなければ null
     * @param target 比べる値を短い文字列にしたもの。基準の側にしかなければ null
     */
    public record Place(String path, @Nullable String base, @Nullable String target) {
    }

    /**
     * 違うところ。中身をたどれる限り、内側のものを挙げる。
     *
     * @param base 基準の値。ほかの側にしかなければ null
     * @param target 比べる値。ほかの側にしかなければ null
     */
    private record Leaf(String path, @Nullable ValueSnapshot base, @Nullable ValueSnapshot target) {

        /**
         * 値が違うと言い切れるか。写せなかったものは、大きさの上限のように、値によらない理由で写せないこともあるので、目印があるとき
         * だけ、それで比べる。隠した値は、null や空でなかったことと、同じ値かどうかが分かる。
         */
        boolean isCertain() {
            if (isKnown(base) && isKnown(target)) {
                return true;
            }
            ValueDigest left = digest(base);
            ValueDigest right = digest(target);
            return left != null && right != null && left.differsFrom(right);
        }

        /** 理由は違っても、写せなかった中身は同じか。 */
        boolean isSame() {
            ValueDigest digest = digest(base);
            return !(isKnown(base) && isKnown(target)) && digest != null && digest.equals(digest(target));
        }

        private static boolean isKnown(@Nullable ValueSnapshot value) {
            return !(value instanceof Omitted omitted) || omitted.mark() != null;
        }

        private static @Nullable ValueDigest digest(@Nullable ValueSnapshot value) {
            return value == null ? null : ValueDigest.of(value);
        }

        boolean isVolatile() {
            if (base == null || target == null) {
                return false;
            }
            if (isKnown(base) && isKnown(target)) {
                return VolatileValues.varies(base, target);
            }
            ValueDigest left = digest(base);
            ValueDigest right = digest(target);
            return left != null && right != null && left.variesFrom(right);
        }

        Place toPlace() {
            int start = 0;
            if (base instanceof Scalar(var _, var left) && target instanceof Scalar(var _, var right)) {
                int same = commonLength(left, right);
                start = same < MAX_TEXT - LEADING ? 0 : same - LEADING;
            }
            String left = text(base, start);
            String right = text(target, start);
            // 1 と 1L のように、型だけが違う。
            return base != null && target != null && left != null && left.equals(right)
                    ? new Place(path, left + "(" + base.kind() + ")", right + "(" + target.kind() + ")")
                    : new Place(path, left, right);
        }
    }

    private final List<Leaf> leaves = new ArrayList<>();

    private ValueDifferences() {
    }

    /** 比べる。どちらかの写しがなければ、違うところも分からない。 */
    public static ValueDifferences of(@Nullable ValueSnapshot base, @Nullable ValueSnapshot target) {
        ValueDifferences differences = new ValueDifferences();
        if (base != null && target != null) {
            differences.compare("", base, target);
        }
        return differences;
    }

    /** 違うと言い切れるところがあるか。 */
    public boolean isCertain() {
        return leaves.stream().anyMatch(Leaf::isCertain);
    }

    /** 毎回変わりそうな値だけが違うか。違うところが分からなければ false。 */
    public boolean isOnlyVolatile() {
        return !leaves.isEmpty() && leaves.stream().allMatch(Leaf::isVolatile);
    }

    /** 違うと言い切れるところ。 */
    public List<Place> places() {
        return leaves.stream().filter(Leaf::isCertain).map(Leaf::toPlace).toList();
    }

    /**
     * どちらかに、同じかどうかを比べられない部分があれば、その最初のものの場所と理由。なければ null。
     *
     * <p>項目にある、遅延読込みの関連などは数えない。
     */
    public static @Nullable String unknown(@Nullable ValueSnapshot base, @Nullable ValueSnapshot target) {
        String reason = base == null ? null : unknown("", base);
        return reason != null || target == null ? reason : unknown("", target);
    }

    private static @Nullable String unknown(String path, ValueSnapshot value) {
        return switch (value) {
            case Omitted omitted -> !omitted.isUnknown() ? null
                    : path.isEmpty() ? omitted.reason() : path + ": " + omitted.reason();
            case OptionalValue(var _, var content) -> content == null ? null : unknown(path, content);
            case Items(var _, var items) -> firstUnknown(items.stream().map(item -> unknown(path + "[]", item)));
            case Entries entries -> firstUnknown(entries.entries().stream()
                    .map(entry -> unknown(path + "[" + text(entry.key(), 0) + "]", entry.value())));
            case Fields(var _, var values) -> firstUnknown(values.entrySet().stream()
                    .map(field -> unknown(join(path, field.getKey()), field.getValue())));
            default -> null;
        };
    }

    private static @Nullable String firstUnknown(Stream<@Nullable String> reasons) {
        return reasons.filter(Objects::nonNull).findFirst().orElse(null);
    }

    private static String join(String path, String name) {
        return path.isEmpty() ? name : path + "." + name;
    }

    private void compare(String path, ValueSnapshot base, ValueSnapshot target) {
        if (base.equals(target)) {
            return;
        }
        switch (base) {
            case OptionalValue(var _, var content) when content != null && target instanceof OptionalValue(var _, var other)
                    && other != null -> compare(path, content, other);
            case Items items when target instanceof Items others -> {
                if (items.isSet() || others.isSet()) {
                    compareSets(path, items.items(), others.items());
                } else {
                    compareItems(path, items.items(), others.items());
                }
            }
            case Entries entries when target instanceof Entries others ->
                compareEntries(path, entries.entries(), others.entries());
            case Fields(var type, var values) when target instanceof Fields(var other, var others) && type == other -> {
                Set<String> names = new LinkedHashSet<>(values.keySet());
                names.addAll(others.keySet());
                names.forEach(name -> compareSides(join(path, name), values.get(name), others.get(name)));
            }
            default -> {
                Leaf leaf = new Leaf(path, base, target);
                if (!leaf.isSame()) {
                    leaves.add(leaf);
                }
            }
        }
    }

    /** 片方にしかなければ、そのことを違いとする。 */
    private void compareSides(String path, @Nullable ValueSnapshot base, @Nullable ValueSnapshot target) {
        if (base != null && target != null) {
            compare(path, base, target);
        } else {
            leaves.add(new Leaf(path, base, target));
        }
    }

    private void compareItems(String path, List<ValueSnapshot> base, List<ValueSnapshot> target) {
        for (int i = 0; i < Math.max(base.size(), target.size()); i++) {
            compareSides(path + "[" + i + "]", at(base, i), at(target, i));
        }
    }

    /** 並ぶ順は、値が同じでも変わることがあるので見ない。 */
    private void compareSets(String path, List<ValueSnapshot> base, List<ValueSnapshot> target) {
        List<ValueSnapshot> left = without(base, target);
        List<ValueSnapshot> right = without(target, base);
        for (int i = 0; i < Math.max(left.size(), right.size()); i++) {
            compareSides(path + "[]", at(left, i), at(right, i));
        }
    }

    private void compareEntries(String path, List<Entry> base, List<Entry> target) {
        Map<ValueSnapshot, ValueSnapshot> others = new LinkedHashMap<>();
        target.forEach(entry -> others.put(entry.key(), entry.value()));
        List<Entry> left = new ArrayList<>();
        for (Entry entry : base) {
            ValueSnapshot other = others.remove(entry.key());
            if (other == null) {
                left.add(entry);
            } else {
                compare(path + "[" + text(entry.key(), 0) + "]", entry.value(), other);
            }
        }
        // 毎回変わりそうな値がキーのこともあるので、残ったものどうしを、キーから比べる。
        List<Entry> right = others.entrySet().stream().map(entry -> new Entry(entry.getKey(), entry.getValue())).toList();
        for (int i = 0; i < Math.max(left.size(), right.size()); i++) {
            Entry entry = at(left, i);
            Entry other = at(right, i);
            if (entry != null && other != null) {
                leaves.add(new Leaf(path.isEmpty() ? "キー" : path + " のキー", entry.key(), other.key()));
                compare(path + "[" + text(entry.key(), 0) + "]", entry.value(), other.value());
            } else if (entry != null) {
                leaves.add(new Leaf(path + "[" + text(entry.key(), 0) + "]", entry.value(), null));
            } else if (other != null) {
                leaves.add(new Leaf(path + "[" + text(other.key(), 0) + "]", null, other.value()));
            }
        }
    }

    private static <T> @Nullable T at(List<T> items, int index) {
        return index < items.size() ? items.get(index) : null;
    }

    private static List<ValueSnapshot> without(List<ValueSnapshot> items, List<ValueSnapshot> others) {
        Set<ValueSnapshot> set = new HashSet<>(others);
        return items.stream().filter(item -> !set.contains(item)).toList();
    }

    private static int commonLength(String base, String target) {
        int length = 0;
        while (length < Math.min(base.length(), target.length()) && base.charAt(length) == target.charAt(length)) {
            length++;
        }
        return length;
    }

    /** 短い文字列にする。中身を持つ値は、要約の項目と同じく、型の名前か件数だけにする。 */
    private static @Nullable String text(@Nullable ValueSnapshot value, int start) {
        return switch (value) {
            case null -> null;
            case Scalar(var type, var text) -> {
                String excerpt = SummaryWriter.excerpt(text, start, MAX_TEXT);
                yield type == String.class || type == Character.class ? SummaryWriter.quote(excerpt) : excerpt;
            }
            case OptionalValue(var _, var content) -> content == null ? "Optional.empty" : "Optional[" + text(content, start) + "]";
            case Items items -> SummaryWriter.count(items.kind(), items.items().size());
            case Entries entries -> SummaryWriter.count("Map", entries.entries().size());
            case Omitted omitted -> text(omitted);
            default -> value.kind();
        };
    }

    private static String text(Omitted omitted) {
        if (omitted.mark() != null) {
            return omitted.mark();
        }
        return omitted.digest() == null ? omitted.reason()
                : (omitted.isSecret() ? "***" : omitted.reason()) + omitted.digest().mark();
    }
}
