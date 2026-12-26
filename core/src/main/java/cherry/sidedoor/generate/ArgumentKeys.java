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

import java.lang.reflect.Member;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import org.jspecify.annotations.Nullable;
import org.springframework.core.GenericTypeResolver;
import org.springframework.util.ClassUtils;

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
     * 見分けに使う値。
     *
     * @param item 引数の項目の名前。引数そのものを使うなら null
     * @param expression 値を得る JavaScript の式
     */
    private record Key(int position, @Nullable String item, String expression) {

        ValueSnapshot value(CallRecord call) {
            ValueSnapshot argument = call.argumentValues().get(position);
            return item == null ? argument : itemOf(argument, item).unwrapped();
        }

        String label() {
            return item == null ? "arg" + position : "arg%d の %s".formatted(position, item);
        }
    }

    /** 同じメソッドのすべての呼出し。先頭は、要求された呼出し。 */
    private final List<CallRecord> calls;

    private final List<Key> keys = new ArrayList<>();

    /**
     * その値の前に確かめる、引数のクラス。宣言の型がもっと広いときに、同じ名前と値の項目を持つ別のクラスと見分ける。
     * どの呼出しでも同じなので、見分けに使う値には含めない。
     */
    private final Map<Key, Class<?>> classes = new HashMap<>();

    /** 使わない引数の理由。 */
    private final List<String> unused = new ArrayList<>();

    /** オブジェクトの引数の、使う項目。 */
    private final List<String> used = new ArrayList<>();

    private final List<String> doubts = new ArrayList<>();

    /** リクエストの内容を表すのに、スクリプトから読めず、条件に使えない項目。 */
    private final List<String> lost = new ArrayList<>();

    private final RequestValues request;

    /** どの呼出しも同じ結果か。 */
    private final boolean uniform;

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
        this.calls = calls;
        this.request = request;
        this.uniform = uniform;
        for (int i = 0; i < calls.getFirst().argumentValues().size(); i++) {
            List<Key> readable = readable(i);
            List<Key> same = readable.stream().filter(key -> counterpart == null || isSame(key, counterpart)).toList();
            if (same.isEmpty() && !readable.isEmpty()) {
                unused.add("arg%d は、比べた呼出しと値が違うので、条件に含めていません".formatted(i));
            }
            List<Key> lasting = same.stream().filter(key -> !isMomentary(key)).toList();
            if (lasting.isEmpty() && !same.isEmpty()) {
                unused.add("arg%d は、%s、条件に含めていません".formatted(i, MOMENTARY));
            }
            lasting.stream().filter(key -> types(values(key)).size() > 1).forEach(key -> doubts
                    .add(key.label() + " の型が呼出しによって違うので、正しく分けられないことがあります"));
            keys.addAll(lasting);
        }
        List<Key> items = keys.stream().filter(key -> key.item() != null).toList();
        // 結果が違うときは、呼出しを分けられるよう、すべて使う。
        // 最初の呼出し自身なら、どの項目もリクエストの内容になる。
        if (!request.isOwn()) {
            findLost(counterpart);
        }
        if (uniform) {
            List<Key> narrowed = narrow(items);
            keys.removeIf(key -> key.item() != null && !narrowed.contains(key));
        }
        items.stream().map(Key::position).distinct()
                .forEach(position -> describeItems(position, declared.get(position)));
    }

    /**
     * 処理した日や時刻で、条件にすると、翌日には効かなくなりそうな値か。同じ日の呼出しどうしを比べても、値は同じなので分からない。
     *
     * <p>配達日のように、リクエストの内容にあるものは除く。呼出しによって違い、結果も違うときは、見分けるのに要るので残し、そのことを
     * 知らせる。
     */
    private boolean isMomentary(Key key) {
        List<ValueSnapshot> values = values(key);
        if (values.stream().noneMatch(value -> value instanceof Scalar scalar && VolatileValues.isPointInTime(scalar)
                && !request.mentions(scalar))) {
            return false;
        }
        if (uniform || Set.copyOf(values).size() == 1) {
            return true;
        }
        doubts.add("%s は、%s、日が変わると、このスタブが効かなくなることがあります".formatted(key.label(), MOMENTARY));
        return false;
    }

    /** その引数から、スクリプトで読めて、どの呼出しにもある値。なければ理由を残す。 */
    private List<Key> readable(int position) {
        List<ValueSnapshot> arguments = calls.stream().map(call -> call.argumentValues().get(position)).toList();
        if (arguments.stream().anyMatch(Omitted.class::isInstance)) {
            return exclude(position, arguments.stream().anyMatch(argument -> argument instanceof Omitted omitted
                    && omitted.isSecret()) ? "隠した値なので" : "写せない値なので");
        }
        if (arguments.stream().noneMatch(Fields.class::isInstance)) {
            return List.of(new Key(position, null, "arg" + position));
        }
        if (!(arguments.getFirst() instanceof Fields fields) || !arguments.stream()
                .allMatch(argument -> argument instanceof Fields(var type, var _) && type == fields.type())) {
            return exclude(position, "呼出しによって null や別の型になるので");
        }
        List<Key> readable = new ArrayList<>();
        List<String> unclear = new ArrayList<>();
        for (String item : fields.values().keySet()) {
            List<ValueSnapshot> values = arguments.stream().map(argument -> itemOf(argument, item)).toList();
            String expression = expression("arg" + position, fields, item, values);
            if (expression != null) {
                readable.add(new Key(position, item, expression));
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
        String comment = "arg%d は、%s、条件に含めていません".formatted(position, reason);
        unused.add(comment);
        doubts.add(comment);
        return List.of();
    }

    /** 項目の値。ないものは、写せないものとみなす。 */
    private static ValueSnapshot itemOf(ValueSnapshot argument, String item) {
        Omitted absent = new Omitted("項目がありません");
        return argument instanceof Fields(var _, var values) ? values.getOrDefault(item, absent) : absent;
    }

    private List<ValueSnapshot> values(Key key) {
        return calls.stream().map(key::value).toList();
    }

    private static Set<Class<?>> types(List<ValueSnapshot> values) {
        return values.stream().filter(Scalar.class::isInstance).map(value -> ((Scalar) value).type())
                .collect(Collectors.toSet());
    }

    private boolean isSame(Key key, CallRecord counterpart) {
        CallRecord call = calls.getFirst();
        int position = key.position();
        // 古い記録からは、写しが消えている。
        return counterpart.argumentValues().get(position) instanceof Omitted
                ? call.arguments().get(position).equals(counterpart.arguments().get(position))
                : key.value(call).equals(key.value(counterpart));
    }

    /**
     * リクエストの内容を表す値と同じ値の項目に絞る。金額や状態のように処理の途中で決まる値を条件にすると、
     * ほかのスタブを替えただけで、スタブが効かなくなるためである。
     */
    private List<Key> narrow(List<Key> items) {
        List<Key> matched = items.stream().filter(key -> request.containsAll(values(key))).toList();
        // 肝心の項目を使えないときは、残りだけでは見分けられないことが多いので、絞らない。
        return matched.isEmpty() || !lost.isEmpty() ? items.stream().limit(MAX_ITEMS).toList() : matched;
    }

    /** ほかの引数や項目が同じ値を持っていれば、それで見分けられる。 */
    private void findLost(@Nullable CallRecord counterpart) {
        CallRecord call = calls.getFirst();
        Set<ValueSnapshot> usable = keys.stream().map(key -> key.value(call)).collect(Collectors.toSet());
        for (int i = 0; i < call.argumentValues().size(); i++) {
            if (!(call.argumentValues().get(i) instanceof Fields(var _, var values))) {
                continue;
            }
            for (String item : values.keySet()) {
                Key key = new Key(i, item, "");
                if (key.value(call) instanceof Scalar scalar && IDENTIFYING.contains(scalar.type())
                        && request.contains(scalar) && !usable.contains(scalar)
                        && (counterpart == null || isSame(key, counterpart))) {
                    lost.add(key.label());
                }
            }
        }
    }

    private void describeItems(int position, Class<?> declared) {
        List<Key> items = keys.stream().filter(key -> key.position() == position).toList();
        if (items.isEmpty()) {
            used.add("arg%d は、ほかの引数の項目で見分けているので、条件に含めていません".formatted(position));
            return;
        }
        String names = items.stream().map(Key::item).filter(Objects::nonNull).collect(Collectors.joining("、"));
        if (calls.getFirst().argumentValues().get(position) instanceof Fields fields && fields.type() != declared) {
            classes.put(items.getFirst(), fields.type());
            names = "%s であることと、%s".formatted(fields.kind(), names);
        }
        used.add("arg%d は、%s で見分けています".formatted(position, names));
    }

    /** 項目の値を読む式。すべての呼出しで単純な値でなければ、また、スクリプトから読めなければ null。 */
    private static @Nullable String expression(String variable, Fields fields, String item,
            List<ValueSnapshot> values) {
        List<ValueSnapshot> scalars = values.stream().map(ValueSnapshot::unwrapped).toList();
        if (!scalars.stream().allMatch(Scalar.class::isInstance) || fields.isHiding(item)) {
            return null;
        }
        Set<Class<?>> types = types(scalars);
        if (!(values.getFirst() instanceof Fields wrapper)) {
            String expression = expression(variable, fields.type(), item, types);
            return expression != null || types.size() > 1 ? expression
                    : wrappedExpression(variable, fields.type(), item, types);
        }
        String outer = values.stream().allMatch(value -> value instanceof Fields(var type, var _) && type == wrapper.type())
                ? expression(variable, fields.type(), item, Set.of(wrapper.type())) : null;
        return outer == null ? null
                : expression(outer, wrapper.type(), wrapper.values().keySet().iterator().next(), types);
    }

    private static @Nullable String expression(String variable, Class<?> type, String item, Set<Class<?>> types) {
        return getters(item, types).filter(getter -> types.equals(Set.of(returnType(type, getter)))).findFirst()
                .map(getter -> ScriptWriter.member(variable, getter) + "?.()")
                .orElseGet(() -> isPublicField(type, item) ? ScriptWriter.member(variable, item) : null);
    }

    /** 項目は標準の値で、取得メソッドは、それを1つだけ包んだレコードを返すとき。 */
    private static @Nullable String wrappedExpression(String variable, Class<?> type, String item,
            Set<Class<?>> types) {
        for (String getter : getters(item, types).toList()) {
            Class<?> wrapper = returnType(type, getter);
            if (wrapper.isRecord() && wrapper.getRecordComponents().length == 1) {
                return expression(ScriptWriter.member(variable, getter) + "?.()", wrapper,
                        wrapper.getRecordComponents()[0].getName(), types);
            }
        }
        return null;
    }

    private static Stream<String> getters(String item, Set<Class<?>> types) {
        String capitalized = Character.toUpperCase(item.charAt(0)) + item.substring(1);
        return Stream.concat(Stream.of(item, "get" + capitalized),
                types.equals(Set.of(Boolean.class)) ? Stream.of("is" + capitalized) : Stream.empty());
    }

    /** スクリプトから呼べる取得メソッドの戻り値の型。なければ {@code void}。 */
    private static Class<?> returnType(Class<?> type, String name) {
        try {
            Method method = type.getMethod(name);
            return isReadable(method)
                    ? ClassUtils.resolvePrimitiveIfNecessary(GenericTypeResolver.resolveReturnType(method, type))
                    : void.class;
        } catch (NoSuchMethodException | LinkageError | TypeNotPresentException e) { // 宣言に現れる型がないこともある。
            return void.class;
        }
    }

    private static boolean isPublicField(Class<?> type, String name) {
        try {
            return isReadable(type.getField(name));
        } catch (NoSuchFieldException | LinkageError e) {
            return false;
        }
    }

    /** 公開されたメンバーを、値を持つオブジェクトから、スクリプトで読めるか。 */
    private static boolean isReadable(Member member) {
        return !Modifier.isStatic(member.getModifiers()) && Stream
                .<Class<?>>iterate(member.getDeclaringClass(), Objects::nonNull, Class::getEnclosingClass)
                .allMatch(type -> Modifier.isPublic(type.getModifiers()));
    }

    boolean isEmpty() {
        return keys.isEmpty();
    }

    /** 呼出しを見分ける値。 */
    List<ValueSnapshot> values(CallRecord call) {
        return keys.stream().map(key -> key.value(call)).toList();
    }

    /** {@link #values(CallRecord)} と同じ値かを調べる式。すべてが成り立てば、同じである。 */
    List<String> conditions(List<ValueSnapshot> values) {
        List<String> conditions = new ArrayList<>();
        for (int i = 0; i < keys.size(); i++) {
            Key key = keys.get(i);
            Class<?> type = classes.get(key);
            if (type != null) {
                conditions.add(ScriptWriter.instance("arg" + key.position(), type));
            }
            conditions.add(ScriptWriter.condition(key.expression(), values.get(i)));
        }
        return conditions;
    }

    /** @param conditional 条件に使うか */
    List<String> comments(boolean conditional) {
        return conditional ? Stream.concat(unused.stream(), used.stream()).toList() : unused;
    }

    /** 別の内容のリクエストにも効くおそれのあること。 */
    List<String> warnings() {
        return lost.isEmpty() ? List.of()
                : List.of("%s は、リクエストの内容を表していますが、スクリプトから読めないので、条件に含めていません。別の内容のリクエストにも効くことがあります"
                        .formatted(String.join("、", lost)));
    }

    /** 結果の違う呼出しを、正しく分けられないおそれのあること。 */
    List<String> doubts() {
        return doubts;
    }
}
