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

import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

import org.jspecify.annotations.Nullable;

import cherry.sidedoor.record.RequestInputs.Distance;

/**
 * 比べる2つの記録の選び方。同じリクエストの、成功したものを基準に、失敗したものを比較先にする。
 *
 * <p>別の内容のリクエストや、スタブの値を元にスクリプトを作らないよう、引数の値の近さとスタブも見る。引数を先に見るのは、別の注文の
 * 値よりは、一部でスタブが動いた同じ注文の値のほうが確かなためである。
 */
public final class RecordPairs {

    /** 新しい順。 */
    private final List<RequestRecord> records;

    /** 記録ごとの、引数の値の目印。すべての組を比べるので、作り直さないようにする。 */
    private final Map<Long, RequestInputs> inputs = new HashMap<>();

    /** 比べる組。 */
    public record Pair(RequestRecord base, RequestRecord target) {
    }

    /** @param records 新しい順の記録 */
    public RecordPairs(List<RequestRecord> records) {
        this.records = records;
    }

    /** 片方か両方を省いた組を、勧めるもので補う。補えなければ null。 */
    public @Nullable Pair complete(@Nullable RequestRecord base, @Nullable RequestRecord target) {
        if (base != null) {
            RequestRecord found = target == null ? targetFor(base) : target;
            return found == null ? null : new Pair(base, found);
        }
        if (target != null) {
            RequestRecord found = baseFor(target);
            return found == null ? null : new Pair(found, target);
        }
        return suggested();
    }

    /** 比べるのに勧める組。基準のある失敗のうち、最も新しいものを比較先にする。なければ null。 */
    public @Nullable Pair suggested() {
        for (RequestRecord target : records) {
            RequestRecord base = target.isFailed() ? baseFor(target) : null;
            if (base != null) {
                return new Pair(base, target);
            }
        }
        return null;
    }

    /**
     * 比較先に合う基準。それより古い成功のうち、引数の値の近いもの、スタブで結果を差し替えていないもの、新しいものの順に優先する。
     * なければ null。
     */
    public @Nullable RequestRecord baseFor(RequestRecord target) {
        return sameRequests(target).filter(each -> !each.isFailed() && each.id() < target.id())
                .min(Comparator.comparing((RequestRecord each) -> distance(target, each))
                        .thenComparing(RequestRecord::isReplaced)).orElse(null);
    }

    /** 基準に合う比較先。失敗のうち、引数の値の近いもの、新しいものの順に優先する。基準より古くてもよい。なければ null。 */
    public @Nullable RequestRecord targetFor(RequestRecord base) {
        return sameRequests(base).filter(RequestRecord::isFailed)
                .min(Comparator.comparing(each -> distance(each, base))).orElse(null);
    }

    private Distance distance(RequestRecord target, RequestRecord base) {
        return inputs(target).distanceFrom(inputs(base));
    }

    private RequestInputs inputs(RequestRecord record) {
        return inputs.computeIfAbsent(record.id(), _ -> record.inputs());
    }

    private Stream<RequestRecord> sameRequests(RequestRecord record) {
        return records.stream().filter(each -> each.id() != record.id() && each.request().equals(record.request()));
    }
}
