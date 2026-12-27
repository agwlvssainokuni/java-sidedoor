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
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

import org.jspecify.annotations.Nullable;

import cherry.sidedoor.record.CallRecord;
import cherry.sidedoor.value.ValueSnapshot;
import cherry.sidedoor.value.ValueSnapshot.Fields;
import cherry.sidedoor.value.ValueSnapshot.Omitted;
import cherry.sidedoor.value.ValueSnapshot.Scalar;
import cherry.sidedoor.value.VolatileValues;

/** 同じメソッドの呼出しを引数で見分けるために、スクリプトの条件に使う値。引数そのものと、オブジェクトの引数の項目がある。 */
final class ArgumentKeys {

    /** 使う項目を絞れないときの上限。 */
    private static final int MAX_ITEMS = 10;

    /** 違う意味の値がたまたま同じになることの少ない型。番号や真偽値は、よく同じになる。 */
    private static final Set<Class<?>> IDENTIFYING = Set.of(String.class, UUID.class, byte[].class);

    private static final String MOMENTARY = "日付や日時で、リクエストの内容に同じ値がないので";

    /**
     * 引数の値のある場所。
     *
     * @param item 引数の項目の名前。引数そのものなら null
     */
    private record Place(int position, @Nullable String item) {

        ValueSnapshot value(CallRecord call) {
            ValueSnapshot argument = call.argumentValues().get(position);
            return item == null ? argument : itemOf(argument, item).unwrapped();
        }

        String label() {
            return item == null ? "arg" + position : "arg%d の %s".formatted(position, item);
        }
    }

    /**
     * 見分けに使う値。
     *
     * @param expression 値を得る JavaScript の式
     */
    private record Key(Place place, String expression) {
    }

    /** 引数の宣言の型。 */
    private final List<Class<?>> declared;

    private final RequestValues request;

    /** 同じメソッドのすべての呼出し。先頭は、要求された呼出し。 */
    private final List<CallRecord> calls;

    /** どの呼出しも同じ結果か。 */
    private final boolean uniform;

    /** 引数の順に並べる。 */
    private final List<Key> keys;

    /** 使わない引数の理由。 */
    private final List<String> unused = new ArrayList<>();

    /** オブジェクトの引数の、使う項目。 */
    private final List<String> used;

    private final List<String> doubts = new ArrayList<>();

    /** リクエストの内容を表すのに、スクリプトから読めず、条件に使えない項目。 */
    private final List<String> lost;

    /**
     * 使う値を選ぶ。
     *
     * @param declared 引数の宣言の型。総称型は、対象のクラスで解決したもの
     * @param request リクエストの内容を表す値
     * @param counterpart 比べた相手の呼出し。値の違うものは使わない
     * @param uniform どの呼出しも同じ結果か
     */
    ArgumentKeys(List<Class<?>> declared, RequestValues request, List<CallRecord> calls,
            @Nullable CallRecord counterpart, boolean uniform) {
        this.declared = declared;
        this.request = request;
        this.calls = calls;
        this.uniform = uniform;
        List<Key> usable = new ArrayList<>();
        for (int i = 0; i < calls.getFirst().argumentValues().size(); i++) {
            usable.addAll(usable(i, counterpart));
        }
        // 最初の呼出し自身なら、どの項目もリクエストの内容になる。
        this.lost = request.isOwn() ? List.of() : findLost(usable, counterpart);
        // 結果が違うときは、呼出しを分けられるよう、すべて使う。
        this.keys = uniform ? narrow(usable, lost) : List.copyOf(usable);
        this.used = usable.stream().map(Key::place).filter(place -> place.item() != null).map(Place::position)
                .distinct().map(this::describeItems).toList();
    }

    /** その引数から、条件に使える値。使わないものと、使うと困るおそれのあるものは、理由を残す。 */
    private List<Key> usable(int position, @Nullable CallRecord counterpart) {
        List<Key> readable = readable(position);
        List<Key> same = readable.stream().filter(key -> counterpart == null || isSame(key.place(), counterpart))
                .toList();
        if (same.isEmpty() && !readable.isEmpty()) {
            unused.add(excluded(position, "比べた呼出しと値が違うので"));
        }
        // 呼出しによって違い、結果も違うときは、見分けるのに要るので残し、そのことを知らせる。
        List<Key> lasting = same.stream().filter(key -> !isMomentary(key) || (!uniform && isVarying(key))).toList();
        if (lasting.isEmpty() && !same.isEmpty()) {
            unused.add(excluded(position, MOMENTARY));
        }
        lasting.stream().filter(this::isMomentary).forEach(key -> doubts.add(
                "%s は、%s、日が変わると、このスタブが効かなくなることがあります".formatted(key.place().label(), MOMENTARY)));
        lasting.stream().filter(key -> ItemExpressions.types(values(key)).size() > 1).forEach(key -> doubts
                .add(key.place().label() + " の型が呼出しによって違うので、正しく分けられないことがあります"));
        return lasting;
    }

    /** その引数から、スクリプトで読めて、どの呼出しにもある値。なければ理由を残す。 */
    private List<Key> readable(int position) {
        List<ValueSnapshot> arguments = calls.stream().map(call -> call.argumentValues().get(position)).toList();
        if (arguments.stream().anyMatch(Omitted.class::isInstance)) {
            return exclude(position, arguments.stream().anyMatch(argument -> argument instanceof Omitted omitted
                    && omitted.isSecret()) ? "隠した値なので" : "写せない値なので");
        }
        if (arguments.stream().noneMatch(Fields.class::isInstance)) {
            return List.of(new Key(new Place(position, null), "arg" + position));
        }
        if (!(arguments.getFirst() instanceof Fields fields) || !arguments.stream()
                .allMatch(argument -> argument instanceof Fields(var type, var _) && type == fields.type())) {
            return exclude(position, "呼出しによって null や別の型になるので");
        }
        List<Key> readable = new ArrayList<>();
        List<String> unclear = new ArrayList<>();
        for (String item : fields.values().keySet()) {
            List<ValueSnapshot> values = arguments.stream().map(argument -> itemOf(argument, item)).toList();
            String expression = ItemExpressions.of("arg" + position, fields, item, values);
            if (expression != null) {
                readable.add(new Key(new Place(position, item), expression));
            } else if (values.stream().map(ValueSnapshot::unwrapped).anyMatch(Omitted.class::isInstance)
                    || Set.copyOf(values).size() > 1) {
                unclear.add(item);
            }
        }
        if (readable.isEmpty()) {
            return exclude(position, "スクリプトから読める単純な値がないので");
        }
        if (!unclear.isEmpty()) {
            doubts.add("arg%d の %s は、見分けに使えないので、条件に含めていません".formatted(position,
                    String.join("、", unclear)));
        }
        return List.copyOf(readable);
    }

    private List<Key> exclude(int position, String reason) {
        String comment = excluded(position, reason);
        unused.add(comment);
        doubts.add(comment);
        return List.of();
    }

    private static String excluded(int position, String reason) {
        return "arg%d は、%s、条件に含めていません".formatted(position, reason);
    }

    /** 項目の値。ないものは、写せないものとみなす。 */
    private static ValueSnapshot itemOf(ValueSnapshot argument, String item) {
        Omitted absent = new Omitted("項目がありません");
        return argument instanceof Fields(var _, var values) ? values.getOrDefault(item, absent) : absent;
    }

    private List<ValueSnapshot> values(Key key) {
        return calls.stream().map(key.place()::value).toList();
    }

    private boolean isSame(Place place, CallRecord counterpart) {
        CallRecord call = calls.getFirst();
        int position = place.position();
        // 古い記録からは、写しが消えている。
        return counterpart.argumentValues().get(position) instanceof Omitted
                ? call.arguments().get(position).equals(counterpart.arguments().get(position))
                : place.value(call).equals(place.value(counterpart));
    }

    /**
     * 処理した日や時刻で、条件にすると、翌日には効かなくなりそうな値か。同じ日の呼出しどうしを比べても、値は同じなので分からない。
     * 配達日のように、リクエストの内容にあるものは除く。
     */
    private boolean isMomentary(Key key) {
        return values(key).stream().anyMatch(value -> value instanceof Scalar scalar
                && VolatileValues.isPointInTime(scalar) && !request.mentions(scalar));
    }

    /** 呼出しによって違う値か。 */
    private boolean isVarying(Key key) {
        return Set.copyOf(values(key)).size() > 1;
    }

    /**
     * リクエストの内容を表すのに、スクリプトから読めない項目を探す。ほかの引数や項目が同じ値を持っていれば、それで見分けられるので
     * 除く。
     *
     * @param usable 条件に使える、すべての値。絞る前のもの
     */
    private List<String> findLost(List<Key> usable, @Nullable CallRecord counterpart) {
        CallRecord call = calls.getFirst();
        Set<ValueSnapshot> found = usable.stream().map(key -> key.place().value(call)).collect(Collectors.toSet());
        List<String> lost = new ArrayList<>();
        for (int i = 0; i < call.argumentValues().size(); i++) {
            if (!(call.argumentValues().get(i) instanceof Fields(var _, var values))) {
                continue;
            }
            for (String item : values.keySet()) {
                Place place = new Place(i, item);
                if (place.value(call) instanceof Scalar scalar && IDENTIFYING.contains(scalar.type())
                        && request.contains(scalar) && !found.contains(scalar)
                        && (counterpart == null || isSame(place, counterpart))) {
                    lost.add(place.label());
                }
            }
        }
        return lost;
    }

    /**
     * 項目を、リクエストの内容を表す値と同じ値のものに絞る。金額や状態のように処理の途中で決まる値を条件にすると、
     * ほかのスタブを替えただけで、スタブが効かなくなるためである。引数そのものは、どれも残す。
     */
    private List<Key> narrow(List<Key> usable, List<String> lost) {
        List<Key> items = usable.stream().filter(key -> key.place().item() != null).toList();
        List<Key> matched = items.stream().filter(key -> request.containsAll(values(key))).toList();
        // 肝心の項目を使えないときは、残りだけでは見分けられないことが多いので、絞らない。
        List<Key> narrowed = matched.isEmpty() || !lost.isEmpty() ? items.stream().limit(MAX_ITEMS).toList() : matched;
        return usable.stream().filter(key -> key.place().item() == null || narrowed.contains(key)).toList();
    }

    private String describeItems(int position) {
        List<String> items = keys.stream().map(Key::place).filter(place -> place.position() == position)
                .map(Place::item).filter(Objects::nonNull).toList();
        if (items.isEmpty()) {
            return "arg%d は、ほかの引数の項目で見分けているので、条件に含めていません".formatted(position);
        }
        Fields narrower = narrowerThanDeclared(position);
        return "arg%d は、%s%s で見分けています".formatted(position,
                narrower == null ? "" : narrower.kind() + " であることと、", String.join("、", items));
    }

    /**
     * 宣言の型のほうが広い、オブジェクトの引数の値。そのときは、同じ名前と値の項目を持つ別のクラスと見分けるため、クラスも確かめる。
     * 宣言の型と同じクラスか、オブジェクトでなければ null。
     */
    private @Nullable Fields narrowerThanDeclared(int position) {
        return calls.getFirst().argumentValues().get(position) instanceof Fields fields
                && fields.type() != declared.get(position) ? fields : null;
    }

    boolean isEmpty() {
        return keys.isEmpty();
    }

    /** 呼出しを見分ける値。引数のクラスは、どの呼出しでも同じなので含めない。 */
    List<ValueSnapshot> values(CallRecord call) {
        return keys.stream().map(key -> key.place().value(call)).toList();
    }

    /** {@link #values(CallRecord)} と同じ値かを調べる式。すべてが成り立てば、同じである。 */
    List<String> conditions(List<ValueSnapshot> values) {
        List<String> conditions = new ArrayList<>();
        int previous = -1;
        for (int i = 0; i < keys.size(); i++) {
            Key key = keys.get(i);
            int position = key.place().position();
            // クラスは、その引数の最初の項目の前で、1度だけ確かめる。
            Fields narrower = position == previous ? null : narrowerThanDeclared(position);
            if (narrower != null) {
                conditions.add(ScriptWriter.instance("arg" + position, narrower.type()));
            }
            conditions.add(ScriptWriter.condition(key.expression(), values.get(i)));
            previous = position;
        }
        return conditions;
    }

    /** 条件に含めなかった引数の理由。 */
    List<String> unused() {
        return unused;
    }

    /** オブジェクトの引数ごとの、条件に使った項目。 */
    List<String> used() {
        return used;
    }

    /** 別の内容のリクエストにも効くおそれのあること。 */
    List<String> notes() {
        return lost.isEmpty() ? List.of()
                : List.of("%s は、リクエストの内容を表していますが、スクリプトから読めないので、条件に含めていません。別の内容のリクエストにも効くことがあります"
                        .formatted(String.join("、", lost)));
    }

    /** 結果の違う呼出しを、正しく分けられないおそれのあること。 */
    List<String> doubts() {
        return doubts;
    }
}
