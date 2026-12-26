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

package cherry.sidedoor.generate;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.zip.CRC32;

import cherry.sidedoor.value.ValueSnapshot;
import cherry.sidedoor.value.ValueSnapshot.Scalar;

/**
 * 記録から作るスタブの名前。条件に使う引数の値から作るので、同じ引数の分を作り直せば同じ名前になって置き換わり、違う引数の分とは
 * 別のスタブになる。
 */
final class StubNames {

    /** ファイル名にもするので、短くする。 */
    private static final int MAX_LENGTH = 40;

    /** スタブの名前に使えない文字。 */
    private static final Pattern FORBIDDEN = Pattern.compile("[\\p{Cntrl}\\u0085\\u2028\\u2029\\uFFFD\\\\/:*?\"<>|]");

    private static final Pattern EDGE = Pattern.compile("^[\\s\\u3000]+|[\\s\\u3000.]+$");

    private StubNames() {
    }

    /**
     * 名前を作る。1つのスクリプトは、リクエストの中の引数の組をすべて持つので、名前にもすべてを使う。
     *
     * @param sets 条件に使う値の組。呼び出した順に並べる。どれも空でない
     */
    static String of(List<List<ValueSnapshot>> sets) {
        String full = sets.stream().map(values -> values.stream().map(StubNames::text).collect(Collectors.joining(",")))
                .collect(Collectors.joining(";"));
        String cut = full.codePointCount(0, full.length()) <= MAX_LENGTH ? full
                : full.substring(0, full.offsetByCodePoints(0, MAX_LENGTH));
        String name = EDGE.matcher(FORBIDDEN.matcher(cut).replaceAll("_")).replaceAll("");
        // 直したり切ったりすると、違う値が同じ名前になりうる。
        return name.equals(full) && !name.isEmpty() ? name : name + "~" + mark(full);
    }

    private static String text(ValueSnapshot value) {
        return value instanceof Scalar scalar ? scalar.text() : value.kind();
    }

    private static String mark(String full) {
        CRC32 crc = new CRC32();
        crc.update(full.getBytes(StandardCharsets.UTF_8));
        return "%08x".formatted(crc.getValue()).substring(0, 6);
    }
}
