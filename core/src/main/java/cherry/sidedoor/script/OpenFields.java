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

package cherry.sidedoor.script;

import java.lang.reflect.Field;
import java.lang.reflect.GenericArrayType;
import java.lang.reflect.ParameterizedType;
import java.lang.reflect.TypeVariable;
import java.math.BigInteger;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Stream;

import org.jspecify.annotations.Nullable;
import org.springframework.core.ResolvableType;

import cherry.sidedoor.value.ObjectFields;

/**
 * {@code T data} や {@code List<T> items} のように、型変数が何かが決まらない項目に入れる値を、元の値に合わせて変換する。
 *
 * <p>オブジェクトのクラスからは、型変数が何かが分からない。宣言の型へ変換しても、オブジェクトリテラルは {@code Map} のまま入り、
 * 使われるまで誤りに気付けない。
 */
final class OpenFields {

    private final ValueConverter valueConverter;

    OpenFields(ValueConverter valueConverter) {
        this.valueConverter = valueConverter;
    }

    /** 型変数が何かが決まらない項目か。 */
    static boolean isOpen(Field field, Class<?> owner) {
        return isOpen(ResolvableType.forField(field, owner), owner, 0);
    }

    private static boolean isOpen(ResolvableType type, Class<?> owner, int depth) {
        if (depth > ValueConverter.MAX_TYPE_DEPTH) {
            return false;
        }
        return switch (type.getType()) {
            // 上限(T extends Number)だけでは、Long か Integer かが決まらない。
            case TypeVariable<?> variable when type.resolve() == null || variable.getGenericDeclaration() == owner -> true;
            case TypeVariable<?> _, ParameterizedType _ ->
                Stream.of(type.getGenerics()).anyMatch(each -> isOpen(each, owner, depth + 1));
            case GenericArrayType _ -> isOpen(type.getComponentType(), owner, depth + 1);
            default -> false;
        };
    }

    /**
     * スクリプトに書いた値を、元の値と同じクラスにする。Java のオブジェクトは、そのまま返す。
     *
     * @param original 元の値。なければ null
     * @throws MisuseException オブジェクトリテラルなどから作る型が決まらないとき
     */
    @Nullable Object adapt(@Nullable Object value, @Nullable Object original) {
        if (value instanceof Map<?, ?> map && original instanceof Map<?, ?> originals) {
            Object key = sample(originals.keySet());
            Object item = sample(originals.values());
            Map<@Nullable Object, @Nullable Object> adapted = new LinkedHashMap<>();
            map.forEach((each, content) -> adapted.put(adapt(each, key), adapt(content, item)));
            return adapted;
        }
        if (value instanceof Collection<?> items && (original == null || original instanceof Collection)) {
            Object item = original instanceof Collection<?> originals ? sample(originals) : null;
            List<@Nullable Object> adapted = new ArrayList<>();
            items.forEach(each -> adapted.add(adapt(each, item)));
            return adapted;
        }
        boolean literal = value instanceof Map;
        if (value == null || !(literal || value instanceof Collection || isScalar(value))
                || (original == null && !literal)) {
            return value;
        }
        if (original == null || original.getClass().getTypeParameters().length > 0
                || (literal && !ObjectFields.isObject(original))) {
            throw new MisuseException("総称型の項目で、型が決まらないので、スクリプトの値からは作れません。"
                    + "make(\"クラス名\", {…}) などで作った Java の値を渡してください");
        }
        return valueConverter.convert(value,
                original instanceof Enum<?> constant ? constant.getDeclaringClass() : original.getClass());
    }

    /** スクリプトの真偽値、文字列、数値、日時({@link ScriptValues} が作るもの)か。 */
    private static boolean isScalar(Object value) {
        return value instanceof Boolean || value instanceof String || value instanceof Integer || value instanceof Long
                || value instanceof BigInteger || value instanceof Double || value instanceof Instant;
    }

    /** 中の値の見本。クラスがそろっていなければ、型が決まらないので null。 */
    private static @Nullable Object sample(Collection<?> originals) {
        List<?> items = originals.stream().filter(Objects::nonNull).toList();
        return items.stream().map(Object::getClass).distinct().count() == 1 ? items.getFirst() : null;
    }
}
