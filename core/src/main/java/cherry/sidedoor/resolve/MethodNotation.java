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

import java.lang.reflect.Method;
import java.util.List;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import org.jspecify.annotations.Nullable;

/** メソッドの表記。 */
public final class MethodNotation {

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
     * 指定されたクラスで型変数を解決した、単純名による表記。例 {@code findById(Long)}
     *
     * @return 解決した引数型が、消去した型と同じなら null
     */
    public static @Nullable String actual(Method method, Class<?> type) {
        List<Class<?>> resolved = MethodSelection.resolvedParameterTypes(method, type);
        return resolved.equals(List.of(method.getParameterTypes())) ? null
                : format(method.getName(), resolved.stream(), Class::getSimpleName);
    }

    private static String format(Method method, Function<Class<?>, String> typeName) {
        return format(method.getName(), Stream.of(method.getParameterTypes()), typeName);
    }

    private static String format(String name, Stream<Class<?>> types, Function<Class<?>, String> typeName) {
        return types.map(typeName).collect(Collectors.joining(",", name + "(", ")"));
    }
}
