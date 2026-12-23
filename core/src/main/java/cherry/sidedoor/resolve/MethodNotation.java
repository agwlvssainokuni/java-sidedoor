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
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.Stream;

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

    private static String format(Method method, Function<Class<?>, String> typeName) {
        return Stream.of(method.getParameterTypes()).map(typeName)
                .collect(Collectors.joining(",", method.getName() + "(", ")"));
    }
}
