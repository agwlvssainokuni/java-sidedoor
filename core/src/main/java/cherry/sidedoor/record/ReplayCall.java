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

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.IntStream;

import org.jspecify.annotations.Nullable;

import cherry.sidedoor.record.CallAlignment.Gap;
import cherry.sidedoor.record.CallAlignment.Matched;
import cherry.sidedoor.record.RecordComparison.Kind;

/**
 * 記録したリクエストを何度でも成功させるために、結果を差し替える候補の呼出し。
 *
 * <p>内側の呼出しを記録していない、末端のものだけにする。リポジトリや外部サービスのクライアントを差し替え、それを使う処理は、本来の
 * コードを動かすためである。
 *
 * @param base 成功した記録の呼出し
 * @param target 比べた記録の、対応する呼出し。なければ null
 * @param difference 比べた記録との違い。{@link Kind#CALL} なら、比べた記録では行わなかった。違いがないか、比べていなければ null
 * @param needed 差し替えないと、同じ失敗を繰り返す見込みがあるか。比べていなければ、いつも true
 */
public record ReplayCall(CallRecord base, @Nullable CallRecord target, @Nullable Kind difference, boolean needed) {

    /**
     * 差し替える候補を、呼び出した順に並べる。
     *
     * @param target 失敗した記録。なければ null
     */
    public static List<ReplayCall> of(RequestRecord base, @Nullable RequestRecord target) {
        List<CallRecord> leaves = leaves(base);
        if (target == null) {
            return leaves.stream().map(leaf -> new ReplayCall(leaf, null, null, true)).toList();
        }
        Map<Integer, CallRecord> counterparts = new HashMap<>();
        Map<Integer, Kind> differences = new HashMap<>();
        for (CallAlignment.Step step : CallAlignment.of(base, target)) {
            switch (step) {
                case Gap gap -> gap.base().forEach(call -> differences.put(call.index(), Kind.CALL));
                case Matched matched -> {
                    counterparts.put(matched.base().index(), matched.target());
                    Kind kind = RecordComparison.compare(matched.base(), matched.target());
                    if (kind != null) {
                        differences.put(matched.base().index(), kind);
                    }
                }
            }
        }
        // 最後の原因より手前で読んだ値は、違っていても、処理は先へ進んでいる。差し替えると、ほかのリクエストに古い値を見せるだけになる。
        int lastCause = leaves.stream().filter(leaf -> isCause(differences.get(leaf.index())))
                .mapToInt(CallRecord::finishOrder).max().orElse(-1);
        return leaves.stream().map(leaf -> {
            CallRecord counterpart = counterparts.get(leaf.index());
            Kind difference = differences.get(leaf.index());
            boolean needed = switch (difference) {
                case null -> false;
                case VALUE -> counterpart != null && leaf.finishOrder() > lastCause
                        && !RecordComparison.differsOnlyInVolatile(difference, leaf, counterpart);
                case EXCEPTION, PRESENCE, TYPE, CALL -> true;
            };
            return new ReplayCall(leaf, counterpart, difference, needed);
        }).toList();
    }

    /** 失敗の原因とみてよい違いか。値だけの違いや、行わなかった処理は、結果であることも多い。 */
    public static boolean isCause(@Nullable Kind difference) {
        return difference == Kind.EXCEPTION || difference == Kind.PRESENCE || difference == Kind.TYPE;
    }

    /** 認証のように、コントローラに入る前の呼出しは、差し替えると、ほかのリクエストにも広く効くので除く。 */
    private static List<CallRecord> leaves(RequestRecord record) {
        List<CallRecord> calls = record.calls();
        return IntStream.range(record.handlerIndex(), calls.size())
                .filter(i -> i + 1 == calls.size() || calls.get(i + 1).depth() <= calls.get(i).depth())
                .mapToObj(calls::get).toList();
    }
}
