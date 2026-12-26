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

import java.time.temporal.Temporal;
import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Pattern;
import java.util.stream.IntStream;

import cherry.sidedoor.record.ValueSnapshot.Entries;
import cherry.sidedoor.record.ValueSnapshot.Entry;
import cherry.sidedoor.record.ValueSnapshot.Fields;
import cherry.sidedoor.record.ValueSnapshot.Items;
import cherry.sidedoor.record.ValueSnapshot.Omitted;
import cherry.sidedoor.record.ValueSnapshot.OptionalValue;
import cherry.sidedoor.record.ValueSnapshot.Scalar;

/** 同じ処理でも毎回変わりそうな値。日時、UUID、乱数から作ったトークンやハッシュ値など。形だけから見当を付ける。 */
final class VolatileValues {

    /** 文と区別できるよう、区切りのない長いもので、英字と数字の両方を含むもの。 */
    private static final Pattern TOKEN = Pattern
            .compile("(?=.*[0-9])(?=.*[A-Za-z])[A-Za-z0-9+/=_.$-]{16,}");

    private VolatileValues() {
    }

    /** バイト列を、乱数やハッシュ値とみなす長さ。Base64 にすると、これより長い。 */
    private static final int MIN_BYTES_TEXT = 22;

    /** 2つの値の違いが、毎回変わりそうな値だけか。違うところが分からなければ false。 */
    static boolean areOnlyDifferences(ValueSnapshot base, ValueSnapshot target) {
        return !base.equals(target) && isSame(base, target);
    }

    /** 毎回変わりそうな値を除けば同じか。 */
    private static boolean isSame(ValueSnapshot base, ValueSnapshot target) {
        if (base.equals(target)) {
            return true;
        }
        return switch (base) {
            case Scalar scalar when target instanceof Scalar other -> scalar.type() == other.type()
                    && (isPointInTime(scalar) || (isRandom(scalar) && isRandom(other)
                            && scalar.text().length() == other.text().length()));
            case OptionalValue(var _, var content) when target instanceof OptionalValue(var _, var other) ->
                content != null && other != null && isSame(content, other);
            case Items(var _, var items) when target instanceof Items(var _, var others) -> isSame(items, others);
            case Entries(var entries) when target instanceof Entries(var others) ->
                isSame(entries.stream().map(Entry::key).toList(), others.stream().map(Entry::key).toList())
                        && isSame(entries.stream().map(Entry::value).toList(),
                                others.stream().map(Entry::value).toList());
            case Fields(var type, var values) when target instanceof Fields(var other, var others) -> type == other
                    && values.keySet().equals(others.keySet())
                    && values.entrySet().stream().allMatch(entry -> isSame(entry, others));
            // 隠した値の多くはハッシュ値で、同じパスワードでも毎回変わる。
            case Omitted omitted when target instanceof Omitted other -> omitted.isSecret() && other.isSecret();
            default -> false;
        };
    }

    private static boolean isSame(Map.Entry<String, ValueSnapshot> field, Map<String, ValueSnapshot> others) {
        ValueSnapshot other = others.get(field.getKey());
        return other != null && isSame(field.getValue(), other);
    }

    private static boolean isSame(List<ValueSnapshot> items, List<ValueSnapshot> others) {
        return items.size() == others.size()
                && IntStream.range(0, items.size()).allMatch(i -> isSame(items.get(i), others.get(i)));
    }

    /** 日時か。 */
    static boolean isPointInTime(Scalar scalar) {
        return Temporal.class.isAssignableFrom(scalar.type()) || Date.class.isAssignableFrom(scalar.type());
    }

    /** 乱数から作ったような値か。 */
    static boolean isRandom(Scalar scalar) {
        return scalar.type() == UUID.class || (scalar.type() == String.class && TOKEN.matcher(scalar.text()).matches())
                || (scalar.type() == byte[].class && scalar.text().length() >= MIN_BYTES_TEXT);
    }
}
