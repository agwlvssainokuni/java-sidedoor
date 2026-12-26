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

import java.nio.charset.StandardCharsets;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.CRC32;

import cherry.sidedoor.value.ValueSnapshot;
import cherry.sidedoor.value.ValueSnapshot.Entries;
import cherry.sidedoor.value.ValueSnapshot.Entry;
import cherry.sidedoor.value.ValueSnapshot.Fields;
import cherry.sidedoor.value.ValueSnapshot.Items;
import cherry.sidedoor.value.ValueSnapshot.Null;
import cherry.sidedoor.value.ValueSnapshot.Omitted;
import cherry.sidedoor.value.ValueSnapshot.OptionalValue;
import cherry.sidedoor.value.ValueSnapshot.Scalar;
import cherry.sidedoor.value.VolatileValues;

/**
 * リクエストの内容を見分けるための、引数の値。場所ごとの値を、どちらも短いハッシュ値で持つ。写しを消した古い記録でも比べられるよう、
 * 写しとは別に、小さくして残す。
 *
 * @param values 引数の値
 * @param changing 同じ内容のリクエストでも毎回変わりそうな値と、中身の一部しか分からない値
 */
public record RequestInputs(Map<Long, Long> values, Map<Long, Long> changing) {

    /** コントローラから直に呼んだものでない呼出しの分。 */
    public static final RequestInputs NONE = new RequestInputs(Map.of(), Map.of());

    /** 多くの処理を呼ぶコントローラや、長い並びのための上限。 */
    static final int MAX_INPUTS = 200;

    /**
     * 引数の値の違い。小さいほど、内容の近いリクエストである。
     *
     * @param values 違う値の数
     * @param changing {@link RequestInputs#changing} の、違う値の数
     */
    record Distance(int values, int changing) implements Comparable<Distance> {

        private static final Comparator<Distance> ORDER = Comparator.comparingInt(Distance::values)
                .thenComparingInt(Distance::changing);

        @Override
        public int compareTo(Distance other) {
            return ORDER.compare(this, other);
        }
    }

    /**
     * 1つの呼出しの引数から作る。要求の本文をそのまま渡すこともあるので、内側のオブジェクトと並びの中もたどる。
     *
     * @param summaries 引数の要約
     * @param contents 引数の、内側までの写し
     */
    static RequestInputs of(List<String> summaries, List<ValueSnapshot> contents) {
        RequestInputs inputs = new RequestInputs(new LinkedHashMap<>(), new LinkedHashMap<>());
        for (int i = 0; i < contents.size(); i++) {
            String place = String.valueOf(i);
            boolean known = switch (contents.get(i)) {
                case Fields(var _, var items) -> inputs.addItems(place, items);
                // 引数にそのまま渡した UUID などは、対象を指すことが多い。
                case Scalar scalar -> inputs.add(place, scalar, VolatileValues.isPointInTime(scalar));
                case ValueSnapshot value -> inputs.add(place, value);
            };
            if (!known) {
                put(inputs.changing, hash(place), hash(summaries.get(i)));
            }
        }
        return inputs;
    }

    /** @param calls コントローラから直に呼んだ処理 */
    static RequestInputs merge(List<CallRecord> calls) {
        RequestInputs merged = new RequestInputs(new LinkedHashMap<>(), new LinkedHashMap<>());
        Map<CallTarget, Integer> counts = new HashMap<>();
        for (CallRecord call : calls) {
            String prefix = call.target() + "/" + counts.merge(call.target(), 1, Integer::sum) + "/";
            call.inputs().values.forEach((place, value) -> put(merged.values, hash(prefix + place), value));
            call.inputs().changing.forEach((place, value) -> put(merged.changing, hash(prefix + place), value));
        }
        return merged;
    }

    /**
     * 内側の値を、場所ごとに加える。
     *
     * @return 中身がすべて分かったか
     */
    private boolean add(String place, ValueSnapshot value) {
        return switch (value) {
            case Scalar scalar ->
                add(place, scalar, VolatileValues.isPointInTime(scalar) || VolatileValues.isRandom(scalar));
            // 値がないことも、内容の違いになる。
            case Null _ -> add(place, "null");
            case OptionalValue(var _, var content) ->
                content == null ? add(place, "null") : add(place, content.unwrapped());
            case Fields(var type, var items) -> {
                add(place, type.getName());
                yield addItems(place, items);
            }
            case Items items -> {
                addWhole(place, items, items.items().size());
                // 集合の並ぶ順は、内容が同じでも変わることがある。
                List<ValueSnapshot> ordered = items.isSet() ? List.of() : items.items();
                boolean known = !items.isSet() || items.stableMark() != null;
                for (int i = 0; i < ordered.size(); i++) {
                    known &= add(place + "[" + i + "]", ordered.get(i).unwrapped());
                }
                yield known;
            }
            case Entries entries -> {
                addWhole(place, entries, entries.entries().size());
                boolean known = true;
                for (Entry entry : entries.entries()) {
                    known &= entry.key() instanceof Scalar key
                            && add(place + "[" + key.text() + "]", entry.value().unwrapped());
                }
                yield known;
            }
            // 隠した値は、同じ値かどうかが分かる。
            case Omitted omitted -> omitted.mark() != null && add(place, omitted.mark());
        };
    }

    private boolean addItems(String place, Map<String, ValueSnapshot> items) {
        boolean known = true;
        for (Map.Entry<String, ValueSnapshot> item : items.entrySet()) {
            known &= add(place + "." + item.getKey(), item.getValue().unwrapped());
        }
        return known;
    }

    /** 並びの全体の値を残す。長さの違いと、上限より後ろの要素の違いも分かる。 */
    private void addWhole(String place, ValueSnapshot value, int size) {
        add(place, size + ":" + value.stableMark());
    }

    private boolean add(String place, Scalar scalar, boolean varies) {
        put(varies ? changing : values, hash(place), hash(scalar.text()));
        return true;
    }

    private boolean add(String place, String value) {
        put(values, hash(place), hash(value));
        return true;
    }

    /** どこかに、その文字列で表す値があるか。 */
    public boolean contains(String text) {
        return values.containsValue(hash(text)) || changing.containsValue(hash(text));
    }

    /** ほかのリクエストとの、引数の値の違い。 */
    Distance distanceFrom(RequestInputs other) {
        return new Distance(differing(values, other.values), differing(changing, other.changing));
    }

    /**
     * 値の違うものの数。
     *
     * <p>どちらかにしかない場所は数えない。失敗したリクエストは途中で終わり、エラー応答の処理のように、失敗したときだけ動くものも
     * ある。同じ場所が1つもなければ、別の処理なので、すべて違うとする。
     */
    private static int differing(Map<Long, Long> values, Map<Long, Long> others) {
        int common = 0;
        int differing = 0;
        for (Map.Entry<Long, Long> input : values.entrySet()) {
            Long other = others.get(input.getKey());
            if (other != null) {
                common++;
                differing += other.equals(input.getValue()) ? 0 : 1;
            }
        }
        return common == 0 ? values.size() : differing;
    }

    private static void put(Map<Long, Long> inputs, long place, long value) {
        if (inputs.size() < MAX_INPUTS) {
            inputs.put(place, value);
        }
    }

    private static long hash(String text) {
        CRC32 crc = new CRC32();
        crc.update(text.getBytes(StandardCharsets.UTF_8));
        return crc.getValue();
    }
}
