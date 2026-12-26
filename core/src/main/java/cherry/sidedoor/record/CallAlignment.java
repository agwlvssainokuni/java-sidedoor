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

/**
 * 2つの記録の呼出しを、終わった順にそろえたもの。
 *
 * <p>初回だけの読込みや登録のように、片方だけで行う呼出しがあっても、その先を比べられるようにする。
 */
final class CallAlignment {

    /** 対応する呼出しの数を先に、引数の同じものの数を次に比べるための重み。記録する呼出しの数の上限より大きい。 */
    private static final int MATCH = 1 << 11;

    /** そろえたものの1つ。 */
    sealed interface Step {
    }

    /** 同じメソッドの呼出しの組。 */
    record Matched(CallRecord base, CallRecord target) implements Step {
    }

    /**
     * 対応する組の間にある、片方だけの呼出し。どちらかは空のことがある。
     *
     * @param cut 外側の呼出し(なければリクエスト)が終わる直前にあるか。そうなら、外側の処理が途中で終わったか、別の道をたどった。
     *     そうでなければ、その後も同じ処理が続いているので、余分なだけである
     */
    record Gap(List<CallRecord> base, List<CallRecord> target, boolean cut) implements Step {

        /** 組の呼出しが、これを囲んでいるか。 */
        boolean isEnclosedBy(Matched outer) {
            return (!base.isEmpty() && encloses(outer.base(), base.getLast()))
                    || (!target.isEmpty() && encloses(outer.target(), target.getLast()));
        }

        /** 指定した組の内側にあるものを除く。 */
        private Gap outside(List<Matched> outers) {
            return new Gap(outside(base, outers.stream().map(Matched::base).toList()),
                    outside(target, outers.stream().map(Matched::target).toList()), cut);
        }

        private static List<CallRecord> outside(List<CallRecord> calls, List<CallRecord> outers) {
            return calls.stream().filter(call -> outers.stream().noneMatch(outer -> encloses(outer, call))).toList();
        }
    }

    private CallAlignment() {
    }

    /** 先に始まって後に終わったものは、囲んでいる。 */
    static boolean encloses(CallRecord outer, CallRecord inner) {
        return outer.index() < inner.index() && outer.finishOrder() > inner.finishOrder();
    }

    /** 同じメソッドの呼出しを、順を保って、できるだけ多く対応させる。同じ数なら、引数の同じものが多いほうにする。 */
    static List<Step> of(RequestRecord base, RequestRecord target) {
        List<CallRecord> left = finished(base);
        List<CallRecord> right = finished(target);
        int[][] scores = scores(left, right);
        List<Step> steps = new ArrayList<>();
        List<CallRecord> skippedLeft = new ArrayList<>();
        List<CallRecord> skippedRight = new ArrayList<>();
        int i = 0;
        int j = 0;
        while (i < left.size() && j < right.size()) {
            int score = score(left.get(i), right.get(j));
            if (score > 0 && scores[i][j] == score + scores[i + 1][j + 1]) {
                Matched matched = new Matched(left.get(i++), right.get(j++));
                addGap(steps, skippedLeft, skippedRight);
                steps.add(matched);
            } else if (scores[i][j] == scores[i + 1][j]) {
                skippedLeft.add(left.get(i++));
            } else {
                skippedRight.add(right.get(j++));
            }
        }
        skippedLeft.addAll(left.subList(i, left.size()));
        skippedRight.addAll(right.subList(j, right.size()));
        addGap(steps, skippedLeft, skippedRight);
        return complete(steps);
    }

    private static List<CallRecord> finished(RequestRecord record) {
        return record.calls().stream().sorted(Comparator.comparingInt(CallRecord::finishOrder)).toList();
    }

    private static void addGap(List<Step> steps, List<CallRecord> left, List<CallRecord> right) {
        if (!left.isEmpty() || !right.isEmpty()) {
            steps.add(new Gap(List.copyOf(left), List.copyOf(right), false));
        }
        left.clear();
        right.clear();
    }

    /**
     * 片方だけの呼出しのある場所を調べる。
     *
     * <p>比べる記録で、スタブが結果を差し替えた呼出しの内側は、なくて当然なので除く。
     */
    private static List<Step> complete(List<Step> steps) {
        List<Matched> replaced = steps.stream().filter(Matched.class::isInstance).map(Matched.class::cast)
                .filter(matched -> matched.target().replaced()).toList();
        List<Step> completed = new ArrayList<>();
        for (int i = 0; i < steps.size(); i++) {
            if (!(steps.get(i) instanceof Gap found)) {
                completed.add(steps.get(i));
                continue;
            }
            Gap gap = found.outside(replaced);
            if (!gap.base().isEmpty() || !gap.target().isEmpty()) {
                boolean last = i == steps.size() - 1;
                completed.add(new Gap(gap.base(), gap.target(),
                        last || (steps.get(i + 1) instanceof Matched next && gap.isEnclosedBy(next))));
            }
        }
        return completed;
    }

    /** {@code [i][j]} は、それぞれの i 番目と j 番目から後ろをそろえたときの、最もよい得点。 */
    private static int[][] scores(List<CallRecord> left, List<CallRecord> right) {
        int[][] scores = new int[left.size() + 1][right.size() + 1];
        for (int i = left.size() - 1; i >= 0; i--) {
            for (int j = right.size() - 1; j >= 0; j--) {
                int score = score(left.get(i), right.get(j));
                scores[i][j] = Math.max(score == 0 ? 0 : score + scores[i + 1][j + 1],
                        Math.max(scores[i + 1][j], scores[i][j + 1]));
            }
        }
        return scores;
    }

    private static int score(CallRecord left, CallRecord right) {
        if (!left.target().equals(right.target())) {
            return 0;
        }
        return left.arguments().equals(right.arguments()) ? MATCH + 1 : MATCH;
    }
}
