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

package cherry.sidedoor.record;

import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;

import org.jspecify.annotations.Nullable;

/**
 * アプリやフレームワークのクラスの項目(フィールド)。値は、メソッドを呼ばずに直に読む。
 *
 * @param fields 読める項目。親のクラスのものが先
 * @param interceptor Hibernate のバイトコード拡張で加えられた、遅延読込みのための項目。なければ null
 */
public record ObjectFields(List<Field> fields, @Nullable Field interceptor) {

    /** Hibernate のバイトコード拡張で加えられた項目の名前の、始めの部分。 */
    private static final String ADDED = "$$_hibernate_";

    private static final String INTERCEPTOR = ADDED + "attributeInterceptor";

    private static final ClassValue<ObjectFields> CACHE = new ClassValue<>() {
        @Override
        protected ObjectFields computeValue(Class<?> type) {
            List<Field> all = new ArrayList<>();
            collect(type, all);
            return new ObjectFields(all.stream().filter(field -> !field.getName().startsWith(ADDED)).toList(),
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
                .filter(field -> !Modifier.isStatic(field.getModifiers()) && !field.isSynthetic())
                .filter(Field::trySetAccessible)
                .forEach(fields::add);
    }

    /** 読み込んでいない項目がありうるか。そのとき、null や 0 の項目は、本当にその値なのかが分からない。 */
    boolean mayBeUnloaded(Object owner) throws IllegalAccessException {
        return interceptor != null && interceptor.get(owner) != null;
    }
}
