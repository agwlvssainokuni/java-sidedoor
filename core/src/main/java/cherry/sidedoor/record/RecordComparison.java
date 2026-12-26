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

import cherry.sidedoor.record.CallAlignment.Gap;
import cherry.sidedoor.record.CallAlignment.Matched;
import cherry.sidedoor.record.CallAlignment.Step;
import cherry.sidedoor.value.ValueDifferences;
import cherry.sidedoor.value.ValueDifferences.Place;
import cherry.sidedoor.value.ValueSnapshot;

/**
 * 2つのリクエストの記録の比較。
 *
 * @param differences 違い。終わった順
 * @param suggested スタブの候補として最も見込みのある違いの、{@code differences} での位置。違いがなければ null
 * @param outsideCalls 記録した呼出しの外で失敗した可能性があるか。比べられなかった呼出しがあれば、言えないので false
 * @param uncompared 違いは見つからなかったが、結果の中身に、比べられない部分のある呼出し。終わった順
 * @param truncated どちらかの記録で、呼出しが多すぎて、途中から記録しなかったか
 * @param rollbackPoints 基準の記録で、更新のトランザクションを始めたか、中で始まったメソッド。候補の呼出しを囲むものを先にする
 */
public record RecordComparison(List<Difference> differences, @Nullable Integer suggested, boolean outsideCalls,
        List<Uncompared> uncompared, boolean truncated, List<RollbackPoint> rollbackPoints) {

    /** 候補の順位のうち、ほかに違いがないときだけ選ぶものに足す数。 */
    private static final int LAST = 4;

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

        /** 片方だけで呼び出した。初回だけの処理や、途中で終わった後の処理など。 */
        CALL
    }

    /**
     * 1つの違い。{@link Kind#CALL} では、続けて行った片方だけの呼出しを1つにまとめ、それぞれの最初のものを示す。
     *
     * @param base 基準の記録の呼出し。なければ null
     * @param target 比べる記録の呼出し。なければ null
     * @param places 戻り値の中の、違う場所。要約だけでは分からないことがあるので示す。写しからは分からなければ空
     * @param baseOnly 基準だけの呼出しの数。{@link Kind#CALL} のほかでは 0
     * @param targetOnly 比べる記録だけの呼出しの数。{@link Kind#CALL} のほかでは 0
     */
    public record Difference(Kind kind, @Nullable CallRecord base, @Nullable CallRecord target, List<Place> places,
            int baseOnly, int targetOnly) {

        private static Difference of(Kind kind, Matched matched) {
            return new Difference(kind, matched.base(), matched.target(),
                    RecordComparison.places(matched.base(), matched.target()), 0, 0);
        }

        private static Difference of(Gap gap) {
            return new Difference(Kind.CALL, gap.base().isEmpty() ? null : gap.base().getFirst(),
                    gap.target().isEmpty() ? null : gap.target().getFirst(), List.of(), gap.base().size(),
                    gap.target().size());
        }
    }

    /**
     * 更新を取り消すスタブを登録する場所。
     *
     * @param transactionInside トランザクションが、呼出しの中で始まるか。始まった後なら false
     */
    public record RollbackPoint(CallTarget target, boolean transactionInside) {
    }

    /**
     * 結果の中身を比べられなかった呼出し。
     *
     * @param call 基準の記録の呼出し
     * @param reason 比べられない部分の、場所と理由
     */
    public record Uncompared(CallRecord call, String reason) {
    }

    /**
     * 見つかった違いと、その場所。
     *
     * @param aside 失敗の原因とは考えにくく、ほかに違いがないときだけ候補にするか
     */
    private record Found(Step step, Difference difference, boolean aside) {
    }

    /** 呼出しを、終わった順に突き合わせる。内側の呼出しが先に終わるので、最初の違いが原因に最も近い。 */
    public static RecordComparison of(RequestRecord base, RequestRecord target) {
        List<Step> steps = CallAlignment.of(base, target);
        List<Found> found = find(steps, base, target);
        List<Uncompared> uncompared = uncompared(steps, base, target);
        boolean truncated = base.truncated() || target.truncated();
        List<Difference> differences = found.stream().map(Found::difference).toList();
        Integer suggested = suggest(found);
        // 余分なだけの呼出しと、値だけの違いでは、ステータスの違いを説明できない。
        boolean explained = found.stream().anyMatch(each -> each.step() instanceof Gap gap ? gap.cut()
                : each.difference().kind() != Kind.VALUE);
        // 比べられなかったところに、手がかりがあるかもしれない。
        boolean outsideCalls = base.status() != target.status() && !explained && uncompared.isEmpty() && !truncated;
        return new RecordComparison(differences, suggested, outsideCalls, uncompared, truncated,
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

    private static List<Found> find(List<Step> steps, RequestRecord base, RequestRecord target) {
        List<Found> found = new ArrayList<>();
        for (Step step : steps) {
            switch (step) {
                case Gap gap -> found.add(new Found(gap, Difference.of(gap), isBeforeHandler(gap, base, target)));
                case Matched matched -> {
                    Kind kind = compare(matched.base(), matched.target());
                    if (kind != null) {
                        found.add(new Found(matched, Difference.of(kind, matched),
                                isBeforeHandler(matched, base, target) || isCovered(matched, steps)));
                    }
                }
            }
        }
        return found;
    }

    /**
     * どちらの記録でも、コントローラに入る前の呼出しか。認証で読む利用者のログインの回数のように、いつも変わるものがあるが、その先へ
     * 進んだので、失敗の原因とは考えにくい。
     */
    private static boolean isBeforeHandler(Step step, RequestRecord base, RequestRecord target) {
        return switch (step) {
            case Gap gap -> gap.base().stream().allMatch(call -> call.index() < base.handlerIndex())
                    && gap.target().stream().allMatch(call -> call.index() < target.handlerIndex());
            case Matched matched -> matched.base().index() < base.handlerIndex()
                    && matched.target().index() < target.handlerIndex();
        };
    }

    /** 外側の呼出しの結果をスタブが差し替えていて、違いがその先に届かないか。 */
    private static boolean isCovered(Matched inner, List<Step> steps) {
        return steps.stream().anyMatch(each -> each instanceof Matched outer && returnsReplaced(outer.target())
                && CallAlignment.encloses(outer.target(), inner.target()));
    }

    /** 違いが見つからなかった呼出しのうち、同じだとは言えないもの。認証などは、手がかりになりにくいので除く。 */
    private static List<Uncompared> uncompared(List<Step> steps, RequestRecord base, RequestRecord target) {
        List<Uncompared> uncompared = new ArrayList<>();
        for (Step step : steps) {
            if (step instanceof Matched(var left, var right) && left.result() != null && right.result() != null
                    && compare(left, right) == null && !isBeforeHandler(step, base, target)) {
                String reason = ValueDifferences.unknown(left.snapshot(), right.snapshot());
                if (reason != null) {
                    uncompared.add(new Uncompared(left, reason));
                }
            }
        }
        return uncompared;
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
     * 候補を選ぶ。同じ順位の中では、スタブで差し替えた結果の違いと、毎回変わりそうな値だけの違いを後にする。スタブの値は、時刻のように、
     * わざと違えてあることが多い。
     */
    private static @Nullable Integer suggest(List<Found> found) {
        return IntStream.range(0, found.size()).boxed()
                .min(Comparator.comparingInt((Integer i) -> rank(found.get(i), found)).thenComparing(i ->
                        returnsReplaced(found.get(i).difference()) || differsOnlyInVolatile(found.get(i).difference())))
                .orElse(null);
    }

    /** 候補の順位。小さいほど優先する。 */
    private static int rank(Found each, List<Found> found) {
        int rank = switch (each.step()) {
            case Gap _ -> 3;
            case Matched matched when isConsequence(matched, each.difference().kind(), found) -> 2;
            case Matched _ -> each.difference().kind() == Kind.VALUE ? 1 : 0;
        };
        return each.aside() ? rank + LAST : rank;
    }

    /**
     * 内側の違いのために、例外で終わったか、別の道をたどった呼出しか。読み込んだ状態を見て例外を投げるサービスなどで、原因は内側にある。
     */
    private static boolean isConsequence(Matched outer, Kind kind, List<Found> found) {
        return (kind == Kind.EXCEPTION || found.stream()
                .anyMatch(each -> each.step() instanceof Gap gap && gap.cut() && gap.isEnclosedBy(outer)))
                && found.stream().anyMatch(each -> each.step() instanceof Matched inner
                        && CallAlignment.encloses(outer.target(), inner.target()) && isCause(each.difference()));
    }

    /** 外側の結果を変えうる違いか。毎回変わりそうな値や、スタブがわざと違えた値だけの違いでは、変わらないことが多い。 */
    private static boolean isCause(Difference difference) {
        return !(difference.kind() == Kind.VALUE && returnsReplaced(difference)) && !differsOnlyInVolatile(difference);
    }

    private static boolean differsOnlyInVolatile(Difference difference) {
        CallRecord base = difference.base();
        CallRecord target = difference.target();
        return difference.kind() == Kind.VALUE && base != null && target != null
                && ValueDifferences.of(base.snapshot(), target.snapshot()).isOnlyVolatile();
    }

    /** 比べる記録で、スタブの値を返したか。スタブが例外を投げたときは、それが失敗の原因になるので、含めない。 */
    private static boolean returnsReplaced(Difference difference) {
        return difference.target() != null && returnsReplaced(difference.target());
    }

    private static boolean returnsReplaced(CallRecord call) {
        return call.replaced() && call.exception() == null;
    }
}
