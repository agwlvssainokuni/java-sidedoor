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

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import java.util.stream.Stream;

import org.jspecify.annotations.Nullable;

/**
 * 2つのリクエストの記録の比較。
 *
 * @param differences 違い。終わった順
 * @param suggested スタブの候補として最も見込みのある違いの、{@code differences} での位置。違いがなければ null
 * @param outsideCalls 記録した呼出しの外で失敗した可能性があるか
 * @param rollbackPoints 基準の記録で、トランザクションを始めたか、中で始まったメソッド
 */
public record RecordComparison(List<Difference> differences, @Nullable Integer suggested, boolean outsideCalls,
        List<RollbackPoint> rollbackPoints) {

    /** 違いの種類。名前は API の契約の一部。 */
    public enum Kind {

        /** 片方だけが例外を投げた、または例外の型が違う。 */
        EXCEPTION,

        /** 戻り値が null・空・0・false かどうかが違う。 */
        PRESENCE,

        /** 戻り値の要約が違う。 */
        VALUE,

        /** 呼び出したメソッドが違う。 */
        CALL
    }

    /**
     * 1つの違い。
     *
     * @param base 基準の記録の呼出し。先に終わっていれば null
     * @param target 比べる記録の呼出し。先に終わっていれば null
     */
    public record Difference(Kind kind, @Nullable CallRecord base, @Nullable CallRecord target) {
    }

    /**
     * 更新を取り消すスタブを登録する場所。
     *
     * @param transactionInside トランザクションが、呼出しの中で始まるか。始まった後なら false
     */
    public record RollbackPoint(CallTarget target, boolean transactionInside) {
    }

    /** 呼出しを、終わった順に突き合わせる。内側の呼出しが先に終わるので、最初の違いが原因に最も近い。 */
    public static RecordComparison of(RequestRecord base, RequestRecord target) {
        List<Difference> differences = differences(finished(base), finished(target));
        Set<Kind> kinds = differences.stream().map(Difference::kind).collect(Collectors.toSet());
        return new RecordComparison(differences, suggest(differences),
                base.status() != target.status() && (kinds.isEmpty() || kinds.equals(Set.of(Kind.VALUE))),
                rollbackPoints(base.calls()));
    }

    private static List<RollbackPoint> rollbackPoints(List<CallRecord> calls) {
        Set<CallTarget> starters = calls.stream().filter(CallRecord::startsTransaction).map(CallRecord::target)
                .collect(Collectors.toSet());
        return calls.stream().filter(call -> call.startsTransaction() || call.transactionInside())
                .map(CallRecord::target).distinct()
                .map(target -> new RollbackPoint(target, !starters.contains(target))).toList();
    }

    private static List<CallRecord> finished(RequestRecord record) {
        return record.calls().stream().sorted(Comparator.comparingInt(CallRecord::finishOrder)).toList();
    }

    private static List<Difference> differences(List<CallRecord> base, List<CallRecord> target) {
        List<Difference> differences = new ArrayList<>();
        for (int i = 0; i < Math.max(base.size(), target.size()); i++) {
            CallRecord left = i < base.size() ? base.get(i) : null;
            CallRecord right = i < target.size() ? target.get(i) : null;
            if (left == null || right == null || !left.target().equals(right.target())) {
                differences.add(new Difference(Kind.CALL, left, right));
                break;
            }
            Kind kind = compare(left, right);
            if (kind != null) {
                differences.add(new Difference(kind, left, right));
            }
        }
        return differences;
    }

    /** 同じメソッドの呼出しの結果を比べる。違いがなければ null。 */
    private static @Nullable Kind compare(CallRecord base, CallRecord target) {
        String thrown = base.exception() == null ? null : base.exception().type();
        if (!Objects.equals(thrown, target.exception() == null ? null : target.exception().type())) {
            return Kind.EXCEPTION;
        }
        // 例外を投げた呼出しと、戻り値のないメソッドには、結果がない。
        if (base.result() == null || target.result() == null || base.result().equals(target.result())) {
            return null;
        }
        return base.result().absent() != target.result().absent() ? Kind.PRESENCE : Kind.VALUE;
    }

    /** 同じ種類の中では、スタブで差し替えた結果の違いを後にする。スタブの値は、時刻のように、わざと違えてあることが多い。 */
    private static @Nullable Integer suggest(List<Difference> differences) {
        return Stream.of(Set.of(Kind.EXCEPTION, Kind.PRESENCE), Set.of(Kind.VALUE), Set.of(Kind.CALL))
                .flatMap(kinds -> IntStream.range(0, differences.size())
                        .filter(i -> kinds.contains(differences.get(i).kind())).boxed()
                        .sorted(Comparator.comparing(i -> returnsReplaced(differences.get(i)))))
                .findFirst().orElse(null);
    }

    /** 比べる記録で、スタブの値を返したか。スタブが例外を投げたときは、それが失敗の原因になるので、含めない。 */
    private static boolean returnsReplaced(Difference difference) {
        CallRecord target = difference.target();
        return target != null && target.replaced() && target.exception() == null;
    }
}
