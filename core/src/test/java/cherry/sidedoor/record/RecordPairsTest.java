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

import static org.assertj.core.api.Assertions.assertThat;

import java.time.OffsetDateTime;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import java.util.stream.Stream;

import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;

import cherry.sidedoor.record.RecordPairs.Pair;

/** 比べる2つの記録の選び方。 */
class RecordPairsTest {

    private static final String POST = "POST /orders";

    private static final CallTarget TARGET = new CallTarget("a.B", "c()");

    /** 引数の値と、毎回変わりそうな値で見分ける記録。 */
    private static RequestRecord record(long id, String request, int status, boolean replaced, List<Integer> values,
            List<Integer> changing) {
        CallRecord call = new CallRecord(0, 0, 0, TARGET, List.of(), List.of(),
                new RequestInputs(inputs(values), inputs(changing)), List.of(), null, null, null, null, false, false,
                false, true, replaced, false);
        return new RequestRecord(id, OffsetDateTime.parse("2026-01-02T03:04:05+09:00"), request, status, null, false,
                List.of(call), 0, 0);
    }

    private static Map<Long, Long> inputs(List<Integer> values) {
        return IntStream.range(0, values.size()).boxed()
                .collect(Collectors.toMap(Integer::longValue, i -> values.get(i).longValue()));
    }

    private static RequestRecord record(long id, String request, int status) {
        return record(id, request, status, false, List.of(), List.of());
    }

    private static RequestRecord record(long id, int status, boolean replaced, Integer... values) {
        return record(id, POST, status, replaced, List.of(values), List.of());
    }

    private static RecordPairs pairs(RequestRecord... records) {
        return new RecordPairs(Stream.of(records).sorted(Comparator.comparingLong(RequestRecord::id).reversed()).toList());
    }

    private static @Nullable List<Long> suggested(RequestRecord... records) {
        Pair pair = pairs(records).suggested();
        return pair == null ? null : List.of(pair.base().id(), pair.target().id());
    }

    private static @Nullable Long id(@Nullable RequestRecord record) {
        return record == null ? null : record.id();
    }

    @Test
    void 成功とその後の失敗がなければ勧めない() {
        assertThat(suggested()).isNull();
        assertThat(suggested(record(1, POST, 404), record(2, POST, 500))).isNull();
        assertThat(suggested(record(1, POST, 201), record(2, POST, 200))).isNull();
        assertThat(suggested(record(1, POST, 500), record(2, POST, 201))).isNull();
        assertThat(suggested(record(1, POST, 201), record(2, POST, 500), record(3, POST, 201))).containsExactly(1L, 2L);
    }

    @Test
    void クエリを含めてリクエストの違うものは組にしない() {
        assertThat(suggested(record(1, "GET /a?x=1", 200), record(2, "GET /a?x=2", 500))).isNull();
        assertThat(suggested(record(1, "GET /a", 200), record(2, "POST /a", 500))).isNull();
    }

    @Test
    void 最も新しい失敗とそれより前の最も新しい成功を勧める() {
        assertThat(suggested(record(1, POST, 201), record(2, POST, 500), record(3, POST, 200), record(4, "GET /a", 500),
                record(5, POST, 500), record(6, POST, 201))).containsExactly(3L, 5L);
        // 最も新しい失敗に相手がなければ、次に新しいもの。
        assertThat(suggested(record(1, POST, 201), record(2, POST, 500), record(3, "GET /a", 500))).containsExactly(1L, 2L);
    }

    @Test
    void 転送は成功400からは失敗とする() {
        assertThat(suggested(record(1, POST, 302), record(2, POST, 400))).containsExactly(1L, 2L);
        assertThat(suggested(record(1, POST, 200), record(2, POST, 399))).isNull();
        assertThat(suggested(record(1, POST, 400), record(2, POST, 500))).isNull();
    }

    @Test
    void 基準は引数の値の近さとスタブの有無と新しさの順に選ぶ() {
        RequestRecord target = record(9, 500, false, 1, 2, 3);
        assertThat(suggested(record(1, 201, false, 1, 2, 4), record(2, 201, false, 1, 5, 6), target)).containsExactly(1L, 9L);
        assertThat(suggested(record(1, 201, true, 1, 2, 3), record(2, 201, false, 1, 2, 4), target)).containsExactly(1L, 9L);
        assertThat(suggested(record(1, 201, false, 1, 2, 3), record(2, 201, true, 1, 2, 3), target)).containsExactly(1L, 9L);
        assertThat(suggested(record(1, 201, false, 1, 2, 3), record(2, 201, false, 1, 2, 3), target)).containsExactly(2L, 9L);
        assertThat(suggested(record(1, 201, true, 7, 8, 9), record(2, 201, true, 7, 8, 9), target)).containsExactly(2L, 9L);
    }

    @Test
    void 毎回変わりそうな値はほかの値が同じときだけ見てスタブの有無より優先する() {
        RequestRecord target = record(9, POST, 500, false, List.of(1), List.of(5, 6));
        RequestRecord near = record(1, POST, 201, true, List.of(1), List.of(5, 7));
        assertThat(suggested(near, record(2, POST, 201, false, List.of(1), List.of(8, 9)), target)).containsExactly(1L, 9L);
        assertThat(suggested(near, record(2, POST, 201, false, List.of(2), List.of(5, 6)), target)).containsExactly(1L, 9L);
    }

    @Test
    void 比較先を決めれば成功でもそれより古い成功を基準にする() {
        RequestRecord first = record(1, POST, 201);
        RequestRecord second = record(3, POST, 200);
        RecordPairs pairs = pairs(first, record(2, POST, 500), second, record(4, POST, 201));
        assertThat(id(pairs.baseFor(second))).isEqualTo(1);
        assertThat(id(pairs.baseFor(first))).isNull();
    }

    @Test
    void 基準を決めれば引数の近い失敗と新しい失敗の順に比較先にする() {
        RequestRecord base = record(5, 201, false, 1);
        assertThat(id(pairs(record(3, 500, false, 1), base, record(7, 500, false, 2)).targetFor(base))).isEqualTo(3);
        assertThat(id(pairs(record(3, 500, false, 1), base, record(7, 500, false, 1)).targetFor(base))).isEqualTo(7);
        assertThat(id(pairs(record(4, POST, 200), base, record(6, "GET /a", 500)).targetFor(base))).isNull();
        // 失敗を基準にしたときは、それ自身を除く。
        RequestRecord failed = record(7, 500, false, 1);
        assertThat(id(pairs(record(3, 500, false, 1), failed).targetFor(failed))).isEqualTo(3);
    }
}
