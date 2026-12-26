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
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.CRC32;

import cherry.sidedoor.record.ValueSnapshot.Fields;
import cherry.sidedoor.record.ValueSnapshot.Omitted;
import cherry.sidedoor.record.ValueSnapshot.Scalar;

/**
 * リクエストの内容を見分けるための、引数の値の目印。{@code 場所:値} の形で、どちらも短いハッシュ値。値そのものは含まない。
 *
 * @param values 引数の値ごとの目印
 * @param changing 同じ内容のリクエストでも毎回変わりそうな値と、中身の一部しか分からない値の目印
 */
public record RequestInputs(List<String> values, List<String> changing) {

    /** ループの中で多くの処理を呼ぶコントローラのための上限。 */
    private static final int MAX_INPUTS = 200;

    /** @param calls コントローラから直に呼んだ処理 */
    static RequestInputs of(List<CallRecord> calls) {
        List<String> values = new ArrayList<>();
        List<String> changing = new ArrayList<>();
        Map<CallTarget, Integer> counts = new HashMap<>();
        for (CallRecord call : calls) {
            String place = call.target() + "/" + counts.merge(call.target(), 1, Integer::sum);
            for (int i = 0; i < call.argumentValues().size(); i++) {
                String argument = place + "/" + i;
                if (!(call.argumentValues().get(i) instanceof Fields(var _, var items))) {
                    // 引数にそのまま渡した UUID などは、対象を指すことが多い。
                    ValueSnapshot value = call.argumentValues().get(i);
                    boolean varies = isUnknown(value) || (value instanceof Scalar scalar && VolatileValues.isPointInTime(scalar));
                    (varies ? changing : values).add(mark(argument, call.arguments().get(i)));
                    continue;
                }
                items.forEach((name, item) -> {
                    ValueSnapshot value = item.unwrapped();
                    if (value instanceof Scalar scalar) {
                        boolean varies = VolatileValues.isPointInTime(scalar) || VolatileValues.isRandom(scalar);
                        (varies ? changing : values).add(mark(argument + "." + name, scalar.text()));
                    } else if (value instanceof Omitted(var _, var secret) && secret != null) {
                        values.add(mark(argument + "." + name, secret));
                    }
                });
                if (items.values().stream().anyMatch(item -> isUnknown(item.unwrapped()))) {
                    changing.add(mark(argument, call.arguments().get(i)));
                }
            }
        }
        return new RequestInputs(limit(values), limit(changing));
    }

    /** 隠した値は、同じ値かどうかが分かる。 */
    private static boolean isUnknown(ValueSnapshot value) {
        return value instanceof Omitted(var _, var secret) && secret == null;
    }

    private static List<String> limit(List<String> marks) {
        return marks.stream().limit(MAX_INPUTS).toList();
    }

    private static String mark(String place, String value) {
        return hash(place) + ":" + hash(value);
    }

    private static String hash(String text) {
        CRC32 crc = new CRC32();
        crc.update(text.getBytes(StandardCharsets.UTF_8));
        return Long.toHexString(crc.getValue());
    }
}
