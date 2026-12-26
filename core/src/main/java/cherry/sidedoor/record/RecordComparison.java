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
import java.util.HashSet;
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
 * @param rollbackPoints 基準の記録で、更新のトランザクションを始めたか、中で始まったメソッド。候補の呼出しを囲むものを先にする
 */
public record RecordComparison(List<Difference> differences, @Nullable Integer suggested, boolean outsideCalls,
        List<RollbackPoint> rollbackPoints) {

    /** 違いの種類。名前は API の契約の一部。 */
    public enum Kind {

        /** 片方だけが例外を投げた、または例外の型が違う。 */
        EXCEPTION,

        /** 戻り値が null・空・0・false かどうかが違う。 */
        PRESENCE,

        /** 戻り値のクラスが違う。失敗を例外にせず、結果の型で返すときなど。 */
        TYPE,

        /** 戻り値の内容が違う。 */
        VALUE,

        /** 呼び出したメソッドが違う。 */
        CALL
    }

    /**
     * 1つの違い。
     *
     * @param base 基準の記録の呼出し。先に終わっていれば null
     * @param target 比べる記録の呼出し。先に終わっていれば null
     * @param places 戻り値の中の、違う場所。要約だけでは分からないことがあるので示す。写しからは分からなければ空
     */
    public record Difference(Kind kind, @Nullable CallRecord base, @Nullable CallRecord target, List<Place> places) {
    }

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
        Integer suggested = suggest(differences);
        return new RecordComparison(differences, suggested,
                base.status() != target.status() && (kinds.isEmpty() || kinds.equals(Set.of(Kind.VALUE))),
                rollbackPoints(base, suggested == null ? null : differences.get(suggested).base()));
    }

    /** 認証のように、コントローラに入る前に終わる処理と、読み取るだけの処理は、取り消しても繰り返せるようにはならないので除く。 */
    private static List<RollbackPoint> rollbackPoints(RequestRecord base, @Nullable CallRecord suggested) {
        List<CallRecord> calls = base.calls().stream().skip(base.handlerIndex()).filter(CallRecord::updatable).toList();
        Set<CallTarget> starters = calls.stream().filter(CallRecord::startsTransaction).map(CallRecord::target)
                .collect(Collectors.toSet());
        Set<CallTarget> enclosing = enclosing(base.calls(), suggested);
        return calls.stream().map(CallRecord::target).distinct()
                .sorted(Comparator.comparing(target -> !enclosing.contains(target)))
                .map(target -> new RollbackPoint(target, !starters.contains(target))).toList();
    }

    /** その呼出し自身と、それを囲む呼出しの対象。 */
    private static Set<CallTarget> enclosing(List<CallRecord> calls, @Nullable CallRecord call) {
        Set<CallTarget> targets = new HashSet<>();
        int depth = Integer.MAX_VALUE;
        for (int i = call == null ? -1 : call.index(); i >= 0; i--) {
            if (calls.get(i).depth() < depth) {
                depth = calls.get(i).depth();
                targets.add(calls.get(i).target());
            }
        }
        return targets;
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
                differences.add(new Difference(Kind.CALL, left, right, List.of()));
                break;
            }
            Kind kind = compare(left, right);
            if (kind != null) {
                differences.add(new Difference(kind, left, right, places(left, right)));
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
        if (base.result() == null || target.result() == null || (base.result().equals(target.result())
                && !ValueDifferences.of(base.snapshot(), target.snapshot()).isCertain())) {
            return null;
        }
        if (base.result().absent() != target.result().absent()) {
            return Kind.PRESENCE;
        }
        Class<?> type = typeOf(base.snapshot());
        Class<?> other = typeOf(target.snapshot());
        return type == null || other == null || type == other ? Kind.VALUE : Kind.TYPE;
    }

    /** 要約を見比べれば分かる、戻り値そのものの違いは除く。 */
    private static List<Place> places(CallRecord base, CallRecord target) {
        if (base.result() == null || target.result() == null) {
            return List.of();
        }
        boolean visible = !base.result().equals(target.result());
        return ValueDifferences.of(base.snapshot(), target.snapshot()).places().stream()
                .filter(place -> !(visible && place.path().isEmpty())).toList();
    }

    /** アプリのクラスのオブジェクトなら、そのクラス。{@code Optional} なら、中のもの。 */
    private static @Nullable Class<?> typeOf(@Nullable ValueSnapshot snapshot) {
        return switch (snapshot) {
            case ValueSnapshot.Fields(var type, var _) -> type;
            case ValueSnapshot.OptionalValue(var _, var content) -> typeOf(content);
            case null, default -> null;
        };
    }

    /**
     * 同じ順位の中では、スタブで差し替えた結果の違いと、毎回変わりそうな値だけの違いを後にする。スタブの値は、時刻のように、
     * わざと違えてあることが多い。
     */
    private static @Nullable Integer suggest(List<Difference> differences) {
        return Stream.of(Set.of(Kind.EXCEPTION, Kind.PRESENCE, Kind.TYPE), Set.of(Kind.VALUE), Set.of(Kind.CALL))
                .flatMap(kinds -> IntStream.range(0, differences.size())
                        .filter(i -> kinds.contains(differences.get(i).kind())).boxed()
                        .sorted(Comparator.comparing(i -> returnsReplaced(differences.get(i))
                                || differsOnlyInVolatile(differences.get(i)))))
                .findFirst().orElse(null);
    }

    private static boolean differsOnlyInVolatile(Difference difference) {
        CallRecord base = difference.base();
        CallRecord target = difference.target();
        return difference.kind() == Kind.VALUE && base != null && target != null
                && ValueDifferences.of(base.snapshot(), target.snapshot()).isOnlyVolatile();
    }

    /** 比べる記録で、スタブの値を返したか。スタブが例外を投げたときは、それが失敗の原因になるので、含めない。 */
    private static boolean returnsReplaced(Difference difference) {
        CallRecord target = difference.target();
        return target != null && target.replaced() && target.exception() == null;
    }
}
