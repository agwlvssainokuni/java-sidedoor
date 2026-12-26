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

package cherry.sidedoor.value;

import java.util.List;
import java.util.function.BiFunction;
import java.util.stream.IntStream;
import java.util.stream.Stream;

import org.jspecify.annotations.Nullable;

import cherry.sidedoor.value.SecretMask.Scope;
import cherry.sidedoor.value.ValueCapture.Captured;
import cherry.sidedoor.value.ValueSnapshot.Fields;
import cherry.sidedoor.value.ValueSnapshot.Omitted;

/** 1つの呼出しの引数を残したもの。元の引数も持つので、呼出しが終わったら手放す。 */
public final class CapturedArguments {

    private final SecretMask mask;

    private final @Nullable Object[] values;

    private final List<Scope> scopes;

    private final List<Captured> captured;

    CapturedArguments(SecretMask mask, @Nullable Object[] values, List<Scope> scopes, List<Captured> captured) {
        this.mask = mask;
        this.values = values;
        this.scopes = scopes;
        this.captured = captured;
    }

    /** 引数の要約。 */
    public List<String> summaries() {
        return captured.stream().map(each -> each.summary().text()).toList();
    }

    /** 引数の写し。 */
    public List<ValueSnapshot> snapshots() {
        return captured.stream().map(Captured::snapshot).toList();
    }

    /**
     * 残したときから値の変わった項目。採番した番号をオブジェクトに入れる処理などを見つける。
     *
     * <p>項目の中のオブジェクトは、残すときと同じく、たどらない。
     */
    public List<ArgumentChange> changes() {
        return IntStream.range(0, values.length).boxed().flatMap(this::changes).toList();
    }

    private Stream<ArgumentChange> changes(int position) {
        // 文字列や数値は、変わらない。
        if (!(captured.get(position).snapshot() instanceof Fields before)) {
            return Stream.empty();
        }
        ValueSnapshot after = new SnapshotReader(mask, ValueCapture.MAX_ARGUMENT).readArgument(values[position],
                scopes.get(position));
        return ValueDifferences.of(before, after).places().stream()
                .map(place -> new ArgumentChange(position, place.path()));
    }

    /** 引数を、残したときと同じ隠す範囲で、読み直す。全体を写せなければ、残したものを使う。 */
    List<ValueSnapshot> reread(BiFunction<@Nullable Object, Scope, ValueSnapshot> read) {
        return IntStream.range(0, values.length).mapToObj(i -> {
            ValueSnapshot snapshot = read.apply(values[i], scopes.get(i));
            return snapshot instanceof Omitted ? captured.get(i).snapshot() : snapshot;
        }).toList();
    }
}
