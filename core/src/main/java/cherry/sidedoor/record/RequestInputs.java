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
import cherry.sidedoor.value.ValueSnapshot.Fields;
import cherry.sidedoor.value.ValueSnapshot.Omitted;
import cherry.sidedoor.value.ValueSnapshot.Scalar;
import cherry.sidedoor.value.VolatileValues;

/**
 * リクエストの内容を見分けるための、引数の値。場所ごとの値を、どちらも短いハッシュ値で持つ。写しを消した古い記録でも比べられるよう、
 * 写しとは別に、小さくして残す。
 *
 * @param values 引数の値
 * @param changing 同じ内容のリクエストでも毎回変わりそうな値と、中身の一部しか分からない値
 */
record RequestInputs(Map<Long, Long> values, Map<Long, Long> changing) {

    /** ループの中で多くの処理を呼ぶコントローラのための上限。 */
    private static final int MAX_INPUTS = 200;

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

    /** @param calls コントローラから直に呼んだ処理 */
    static RequestInputs of(List<CallRecord> calls) {
        Map<Long, Long> values = new LinkedHashMap<>();
        Map<Long, Long> changing = new LinkedHashMap<>();
        Map<CallTarget, Integer> counts = new HashMap<>();
        for (CallRecord call : calls) {
            String place = call.target() + "/" + counts.merge(call.target(), 1, Integer::sum);
            for (int i = 0; i < call.argumentValues().size(); i++) {
                String argument = place + "/" + i;
                if (!(call.argumentValues().get(i) instanceof Fields(var _, var items))) {
                    // 引数にそのまま渡した UUID などは、対象を指すことが多い。
                    ValueSnapshot value = call.argumentValues().get(i);
                    boolean varies = isUnknown(value) || (value instanceof Scalar scalar && VolatileValues.isPointInTime(scalar));
                    put(varies ? changing : values, argument, call.arguments().get(i));
                    continue;
                }
                items.forEach((name, item) -> {
                    ValueSnapshot value = item.unwrapped();
                    if (value instanceof Scalar scalar) {
                        boolean varies = VolatileValues.isPointInTime(scalar) || VolatileValues.isRandom(scalar);
                        put(varies ? changing : values, argument + "." + name, scalar.text());
                    } else if (value instanceof Omitted(var _, var secret) && secret != null) {
                        put(values, argument + "." + name, secret);
                    }
                });
                if (items.values().stream().anyMatch(item -> isUnknown(item.unwrapped()))) {
                    put(changing, argument, call.arguments().get(i));
                }
            }
        }
        return new RequestInputs(values, changing);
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

    /** 隠した値は、同じ値かどうかが分かる。 */
    private static boolean isUnknown(ValueSnapshot value) {
        return value instanceof Omitted(var _, var secret) && secret == null;
    }

    private static void put(Map<Long, Long> inputs, String place, String value) {
        if (inputs.size() < MAX_INPUTS) {
            inputs.put(hash(place), hash(value));
        }
    }

    private static long hash(String text) {
        CRC32 crc = new CRC32();
        crc.update(text.getBytes(StandardCharsets.UTF_8));
        return crc.getValue();
    }
}
