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

package cherry.sidedoor.resolve;

import java.lang.reflect.MalformedParameterizedTypeException;
import java.lang.reflect.Method;
import java.lang.reflect.Type;
import java.lang.reflect.TypeVariable;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import org.jspecify.annotations.Nullable;
import org.springframework.core.ResolvableType;

/** メソッドの表記。 */
public final class MethodNotation {

    /** 解決できない型。 */
    private static final String UNKNOWN = "?";

    private MethodNotation() {
    }

    /** 正規の表記。例 {@code find(java.lang.String[])} */
    public static String canonical(Method method) {
        return format(method, Class::getTypeName);
    }

    /** 単純名による表記。例 {@code find(String[])} */
    public static String shortened(Method method) {
        return format(method, Class::getSimpleName);
    }

    /**
     * 候補の中での表示用の表記を返す関数。単純名の表記が候補の中で1つだけならそれ、重複するなら正規の表記。
     *
     * @param candidates 同じクラスで指定できるメソッド
     */
    public static Function<Method, String> display(List<Method> candidates) {
        Map<String, Long> counts = candidates.stream()
                .collect(Collectors.groupingBy(MethodNotation::shortened, Collectors.counting()));
        return method -> counts.getOrDefault(shortened(method), 0L) == 1 ? shortened(method) : canonical(method);
    }

    /**
     * 指定されたクラスで型変数を解決した、単純名による表記。例 {@code findById(Long)}
     *
     * @return 解決した引数型が、消去した型と同じなら null
     */
    public static @Nullable String actual(Method method, Class<?> type) {
        List<Class<?>> resolved = MethodSelection.resolvedParameterTypes(method, type);
        return resolved.equals(List.of(method.getParameterTypes())) ? null
                : format(method.getName(), resolved.stream(), Class::getSimpleName);
    }

    /**
     * 指定されたクラスで型変数を解決した、単純名による戻り値の型。例 {@code Optional<Customer>}
     *
     * @return 消去した型の単純名と同じか、分かることが増えないなら null
     */
    public static @Nullable String actualReturnType(Method method, Class<?> type) {
        String actual;
        try {
            actual = describe(ResolvableType.forMethodReturnType(method, type), new HashSet<>());
        } catch (LinkageError | TypeNotPresentException | MalformedParameterizedTypeException e) {
            // 型引数のクラスがクラスパスにないときなど。
            return null;
        }
        return actual.equals(UNKNOWN) || actual.equals(method.getReturnType().getSimpleName()) ? null : actual;
    }

    /** @param variables 外側で書いている途中の型変数。{@code T extends Comparable<T>} のような循環を止める */
    private static String describe(ResolvableType type, Set<Type> variables) {
        if (type.isArray()) {
            String component = describe(type.getComponentType(), variables);
            return component.equals(UNKNOWN) ? UNKNOWN : component + "[]";
        }
        Class<?> resolved = type.resolve();
        boolean variable = type.getType() instanceof TypeVariable<?>;
        if (resolved == null || (variable && !variables.add(type.getType()))) {
            return UNKNOWN;
        }
        List<String> generics = Stream.of(type.getGenerics()).map(generic -> describe(generic, variables)).toList();
        if (variable) {
            variables.remove(type.getType());
        }
        return generics.stream().allMatch(UNKNOWN::equals) ? resolved.getSimpleName()
                : resolved.getSimpleName() + "<" + String.join(",", generics) + ">";
    }

    private static String format(Method method, Function<Class<?>, String> typeName) {
        return format(method.getName(), Stream.of(method.getParameterTypes()), typeName);
    }

    private static String format(String name, Stream<Class<?>> types, Function<Class<?>, String> typeName) {
        return types.map(typeName).collect(Collectors.joining(",", name + "(", ")"));
    }
}
