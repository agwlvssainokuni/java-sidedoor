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

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import org.jspecify.annotations.Nullable;

import cherry.sidedoor.record.CallRecord;
import cherry.sidedoor.record.CallTarget;
import cherry.sidedoor.record.RequestRecord;
import cherry.sidedoor.value.ValueSnapshot;
import cherry.sidedoor.value.ValueSnapshot.Fields;
import cherry.sidedoor.value.ValueSnapshot.Scalar;
import cherry.sidedoor.value.VolatileValues;

/** リクエストの内容を表す値。コントローラから直に呼んだ処理のうち、先に始まったものの引数を使う。 */
final class RequestValues {

    /** 注意に示す値の数。 */
    private static final int MAX_SHOWN = 2;

    /** 注意に示す値の長さ。 */
    private static final int MAX_LENGTH = 30;

    /** リクエストを見分ける値の型。数量のような数は、違うリクエストでもよく同じになる。 */
    private static final Set<Class<?>> IDENTIFYING = Set.of(String.class, UUID.class);

    /** 引数の名前の調べ方。 */
    interface ParameterNames {

        /** 引数の名前。分からなければ null。 */
        @Nullable String of(CallTarget target, int position);
    }

    /**
     * 値の1つ。
     *
     * @param item オブジェクトの引数の項目の名前。引数そのものなら null
     */
    private record Named(CallTarget target, int position, @Nullable String item, Scalar value) {

        String describe(ParameterNames names) {
            String text = StubScriptGenerator.singleLine(value.text(), MAX_LENGTH);
            String name = item == null ? names.of(target, position) : item;
            return name == null ? text : name + "(" + text + ")";
        }
    }

    /** 同じメソッドのすべての呼出し。 */
    private final List<CallRecord> calls;

    /** 先に始まったもの。後のものの引数には、処理の途中で決まる値が入りうる。 */
    private final List<CallRecord> preceding;

    /** 値を得る呼出し。先に始まったものがなければ、最初のもの(呼出し自身のことが多い)とする。 */
    private final List<CallRecord> sources;

    private final Set<ValueSnapshot> values;

    /** @param calls 同じメソッドのすべての呼出し */
    RequestValues(RequestRecord record, List<CallRecord> calls) {
        this.calls = calls;
        int index = calls.stream().mapToInt(CallRecord::index).min().orElseThrow();
        this.preceding = record.outermostCalls().stream().filter(call -> call.index() < index).toList();
        this.sources = preceding.isEmpty() ? record.outermostCalls().subList(0, 1) : preceding;
        this.values = sources.stream().flatMap(RequestValues::named).map(Named::value).collect(Collectors.toSet());
    }

    /** 引数と、オブジェクトの引数が直に持つ項目のうち、標準の1つの値。 */
    private static Stream<Named> named(CallRecord call) {
        List<Named> values = new ArrayList<>();
        for (int i = 0; i < call.argumentValues().size(); i++) {
            int position = i;
            if (call.argumentValues().get(i) instanceof Fields(var _, var items)) {
                items.forEach((name, item) -> {
                    if (item.unwrapped() instanceof Scalar scalar) {
                        values.add(new Named(call.target(), position, name, scalar));
                    }
                });
            } else if (call.argumentValues().get(i) instanceof Scalar scalar) {
                values.add(new Named(call.target(), position, null, scalar));
            }
        }
        return values.stream();
    }

    /** 先に始まったものがなく、呼出し自身の引数を、リクエストの内容とみなすか。 */
    boolean isOwn() {
        return preceding.isEmpty();
    }

    boolean contains(ValueSnapshot value) {
        return values.contains(value);
    }

    boolean containsAll(Collection<ValueSnapshot> others) {
        return values.containsAll(others);
    }

    /** 内側のオブジェクトや並びの中も含めて、同じ文字列で表す値があるか。日付を、文字列で受け取ることもある。 */
    boolean mentions(Scalar scalar) {
        return sources.stream().anyMatch(call -> call.inputs().contains(scalar.text()));
    }

    /**
     * 引数の同じ呼出しなら、ほかのリクエストにも効くことの注意。
     *
     * <p>多くの呼出しは、リクエストの内容の一部だけを受け取る。何か足りないだけで知らせると、注意が読まれなくなるので、見分けるのに
     * 最も使われそうな、最初の文字列(注文番号など)がないときだけにする。顧客や数量のように、後にあるものだけがないときは知らせない。
     *
     * @return 知らせることがなければ null
     */
    @Nullable String sharedWarning(ParameterNames names) {
        List<Named> identifying = identifying();
        if (identifying.isEmpty() || !isMissing(identifying.getFirst())) {
            return null;
        }
        List<Named> missing = identifying.stream().filter(this::isMissing).toList();
        return "引数に %s%sが見当たらないので、引数の同じ呼出しなら、ほかのリクエストにもこの結果を返します".formatted(
                missing.stream().limit(MAX_SHOWN).map(each -> each.describe(names)).collect(Collectors.joining("、")),
                missing.size() > MAX_SHOWN ? "など" : "");
    }

    /** リクエストを見分けるのに使われそうな値。呼出しを囲む処理のものを優先する。補助の処理が、先に呼ばれることがあるためである。 */
    private List<Named> identifying() {
        if (preceding.isEmpty()) {
            return List.of();
        }
        CallRecord last = preceding.getLast();
        List<Named> enclosing = calls.stream().allMatch(call -> call.depth() > last.depth()) ? identifying(List.of(last))
                : List.of();
        return enclosing.isEmpty() ? identifying(preceding) : enclosing;
    }

    private static List<Named> identifying(List<CallRecord> sources) {
        Map<String, Named> found = new LinkedHashMap<>();
        Map<String, Named> random = new LinkedHashMap<>();
        for (Named each : sources.stream().flatMap(RequestValues::named).toList()) {
            Scalar value = each.value();
            if (!IDENTIFYING.contains(value.type()) || value.text().isBlank()) {
                continue;
            }
            if (!VolatileValues.isRandom(value)) {
                found.putIfAbsent(value.text(), each);
            } else if (each.item() == null) {
                random.putIfAbsent(value.text(), each);
            }
        }
        // オブジェクトの中の UUID などは、追跡用に毎回変わるもの、引数にそのまま渡したものは、対象を指すものであることが多い。
        return List.copyOf((found.isEmpty() ? random : found).values());
    }

    /** どれかの呼出しの引数にないか。「注文 A-1 の受付」のように、ほかの文字列の中にあってもよい。 */
    private boolean isMissing(Named value) {
        return !calls.stream().allMatch(call -> named(call)
                .anyMatch(each -> each.value().text().contains(value.value().text())));
    }
}
