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
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import org.jspecify.annotations.Nullable;
import org.springframework.core.GenericTypeResolver;
import org.springframework.util.ClassUtils;

import cherry.sidedoor.value.ValueSnapshot;
import cherry.sidedoor.value.ValueSnapshot.Fields;
import cherry.sidedoor.value.ValueSnapshot.Scalar;

/**
 * オブジェクトの項目の値を、スクリプトから読む式を作る。
 *
 * <p>写しは、公開されていない項目からも作るが、スクリプトから読めるのは、公開されたメンバーだけである。そこで、クラスの作りを調べ、
 * 名前と型から、項目と同じ値を返すとみてよいものを使う。
 */
final class ItemExpressions {

    private ItemExpressions() {
    }

    /**
     * 式を作る。すべての呼出しで単純な値でなければ、また、スクリプトから読めなければ null。
     *
     * @param variable オブジェクトを持つ変数
     * @param fields どれかの呼出しのオブジェクト
     * @param values すべての呼出しの、その項目の値
     */
    static @Nullable String of(String variable, Fields fields, String item, List<ValueSnapshot> values) {
        List<ValueSnapshot> scalars = values.stream().map(ValueSnapshot::unwrapped).toList();
        if (!scalars.stream().allMatch(Scalar.class::isInstance) || fields.isHiding(item)) {
            return null;
        }
        Set<Class<?>> types = types(scalars);
        if (!(values.getFirst() instanceof Fields wrapper)) {
            String expression = expression(variable, fields.type(), item, types);
            return expression != null ? expression : wrappedExpression(variable, fields.type(), item, types);
        }
        String outer = values.stream().allMatch(value -> value instanceof Fields(var type, var _) && type == wrapper.type())
                ? expression(variable, fields.type(), item, Set.of(wrapper.type())) : null;
        return outer == null ? null
                : expression(outer, wrapper.type(), wrapper.values().keySet().iterator().next(), types);
    }

    /** 標準の値の型。 */
    static Set<Class<?>> types(List<ValueSnapshot> values) {
        return values.stream().filter(Scalar.class::isInstance).map(value -> ((Scalar) value).type())
                .collect(Collectors.toSet());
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
}
