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

package cherry.sidedoor.stub;

import java.lang.reflect.Member;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import org.jspecify.annotations.Nullable;
import org.springframework.core.GenericTypeResolver;
import org.springframework.util.ClassUtils;

import cherry.sidedoor.record.CallRecord;
import cherry.sidedoor.record.RequestRecord;
import cherry.sidedoor.record.ValueSnapshot;
import cherry.sidedoor.record.ValueSnapshot.Fields;
import cherry.sidedoor.record.ValueSnapshot.Omitted;
import cherry.sidedoor.record.ValueSnapshot.Scalar;

/** 同じメソッドの呼出しを引数で見分けるために、スクリプトの条件に使う値。引数そのものと、オブジェクトの引数の項目がある。 */
final class ArgumentKeys {

    /** 使う項目を絞れないときの上限。 */
    private static final int MAX_ITEMS = 10;

    /**
     * 見分けに使う値。
     *
     * @param item 引数の項目の名前。引数そのものを使うなら null
     * @param expression 値を得る JavaScript の式
     */
    private record Key(int position, @Nullable String item, String expression) {

        ValueSnapshot value(CallRecord call) {
            ValueSnapshot argument = call.argumentValues().get(position);
            return item == null ? argument : itemOf(argument, item);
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

    /**
     * 使う値を選ぶ。
     *
     * @param declared 引数の宣言の型。総称型は、対象のクラスで解決したもの
     * @param counterpart 比べた相手の呼出し。値の違うものは使わない
     * @param uniform どの呼出しも同じ結果か
     */
    ArgumentKeys(List<Class<?>> declared, RequestRecord record, List<CallRecord> calls,
            @Nullable CallRecord counterpart, boolean uniform) {
        this.calls = calls;
        for (int i = 0; i < calls.getFirst().argumentValues().size(); i++) {
            List<Key> readable = readable(i);
            List<Key> same = readable.stream().filter(key -> counterpart == null || isSame(key, counterpart)).toList();
            if (same.isEmpty() && !readable.isEmpty()) {
                unused.add("arg%d は、比べた呼出しと値が違うので、条件に含めていません".formatted(i));
            }
            same.stream().filter(key -> types(values(key)).size() > 1).forEach(key -> doubts
                    .add(key.label() + " の型が呼出しによって違うので、正しく分けられないことがあります"));
            keys.addAll(same);
        }
        List<Key> items = keys.stream().filter(key -> key.item() != null).toList();
        // 結果が違うときは、呼出しを分けられるよう、すべて使う。
        if (uniform) {
            List<Key> narrowed = narrow(items, record.calls().getFirst());
            keys.removeIf(key -> key.item() != null && !narrowed.contains(key));
        }
        items.stream().map(Key::position).distinct()
                .forEach(position -> describeItems(position, declared.get(position)));
    }

    /** その引数から、スクリプトで読めて、どの呼出しにもある値。なければ理由を残す。 */
    private List<Key> readable(int position) {
        List<ValueSnapshot> arguments = calls.stream().map(call -> call.argumentValues().get(position)).toList();
        if (arguments.stream().anyMatch(Omitted.class::isInstance)) {
            return exclude(position, "写せない値なので");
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
            } else if (values.stream().anyMatch(Omitted.class::isInstance) || Set.copyOf(values).size() > 1) {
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
     * リクエストの内容を表す、最初の呼出しの引数と同じ値の項目に絞る。金額や状態のように処理の途中で決まる値を条件にすると、
     * ほかのスタブを替えただけで、スタブが効かなくなるためである。
     */
    private List<Key> narrow(List<Key> items, CallRecord first) {
        Set<ValueSnapshot> request = first.argumentValues().stream()
                .flatMap(argument -> argument instanceof Fields(var _, var values) ? values.values().stream()
                        : Stream.of(argument))
                .filter(Scalar.class::isInstance).collect(Collectors.toSet());
        List<Key> matched = items.stream().filter(key -> request.containsAll(values(key))).toList();
        return matched.isEmpty() ? items.stream().limit(MAX_ITEMS).toList() : matched;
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
        if (!values.stream().allMatch(Scalar.class::isInstance) || fields.isHiding(item)) {
            return null;
        }
        Set<Class<?>> types = types(values);
        String capitalized = Character.toUpperCase(item.charAt(0)) + item.substring(1);
        List<String> getters = new ArrayList<>(List.of(item, "get" + capitalized));
        if (types.equals(Set.of(Boolean.class))) {
            getters.add("is" + capitalized);
        }
        return getters.stream().filter(getter -> isGetter(fields.type(), getter, types)).findFirst()
                .map(getter -> ScriptWriter.member(variable, getter) + "?.()")
                .orElseGet(() -> isPublicField(fields.type(), item) ? ScriptWriter.member(variable, item) : null);
    }

    private static boolean isGetter(Class<?> type, String name, Set<Class<?>> valueTypes) {
        try {
            Method method = type.getMethod(name);
            return isReadable(method) && valueTypes.equals(Set.of(
                    ClassUtils.resolvePrimitiveIfNecessary(GenericTypeResolver.resolveReturnType(method, type))));
        } catch (NoSuchMethodException | LinkageError | TypeNotPresentException e) { // 宣言に現れる型がないこともある。
            return false;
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

    /** 結果の違う呼出しを、正しく分けられないおそれのあること。 */
    List<String> doubts() {
        return doubts;
    }
}
