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

import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

import org.jspecify.annotations.Nullable;

/**
 * アプリやフレームワークのクラスの項目(フィールド)。値は、メソッドを呼ばずに直に読む。
 *
 * @param fields 読める項目。親のクラスのものが先
 * @param synthetic コンパイラが加えた項目。内部クラスの、外側のオブジェクトなど
 * @param interceptor Hibernate のバイトコード拡張で加えられた、遅延読込みのための項目。なければ null
 */
public record ObjectFields(List<Field> fields, List<Field> synthetic, @Nullable Field interceptor) {

    /** Hibernate のバイトコード拡張で加えられた項目の名前の、始めの部分。 */
    private static final String ADDED = "$$_hibernate_";

    private static final String INTERCEPTOR = ADDED + "attributeInterceptor";

    private static final ClassValue<ObjectFields> CACHE = new ClassValue<>() {
        @Override
        protected ObjectFields computeValue(Class<?> type) {
            List<Field> all = new ArrayList<>();
            collect(type, all);
            List<Field> original = all.stream().filter(field -> !field.getName().startsWith(ADDED)).toList();
            return new ObjectFields(original.stream().filter(field -> !field.isSynthetic()).toList(),
                    original.stream().filter(Field::isSynthetic).toList(),
                    all.stream().filter(field -> field.getName().equals(INTERCEPTOR)).findFirst().orElse(null));
        }
    };

    public static ObjectFields of(Class<?> type) {
        return CACHE.get(type);
    }

    /** JDK のクラスから継承した項目は、読むことが許されていないので除く。 */
    private static void collect(Class<?> type, List<Field> fields) {
        if (JdkValues.isJdk(type)) {
            return;
        }
        collect(type.getSuperclass(), fields);
        Stream.of(type.getDeclaredFields())
                .filter(field -> !Modifier.isStatic(field.getModifiers()))
                .filter(Field::trySetAccessible)
                .forEach(fields::add);
    }

    /** 項目を読めば内容が分かる、アプリやフレームワークのクラスのオブジェクトか。 */
    public static boolean isObject(Object value) {
        Class<?> type = value.getClass();
        return !(value instanceof Collection || value instanceof Map || type.isArray() || JdkValues.isJdk(type)
                || TypeNames.isOpaque(type) || extendsJdk(type));
    }

    /** 値を1つだけ包んだオブジェクトか。 */
    static boolean isWrapper(Object value) {
        return isObject(value) && of(value.getClass()).fields().size() == 1;
    }

    /** JDK のクラスを継承しているか。親から継承した値を読めない。列挙型も当てはまる。 */
    private static boolean extendsJdk(Class<?> type) {
        for (Class<?> parent = type; parent != Object.class && parent != Record.class; parent = parent
                .getSuperclass()) {
            if (JdkValues.isJdk(parent)) {
                return true;
            }
        }
        return false;
    }

    /** 読み込んでいない可能性があるか。null や 0 の項目は、本当にその値なのかが分からないことがある。 */
    public boolean isUnloaded(Object owner, Field field, @Nullable Object value) throws IllegalAccessException {
        return interceptor != null && interceptor.get(owner) != null
                && (value == null || (field.getType().isPrimitive() && JdkValues.isAbsent(value)));
    }
}
