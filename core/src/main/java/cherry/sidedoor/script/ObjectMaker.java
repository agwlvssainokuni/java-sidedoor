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

import java.lang.reflect.Array;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Modifier;
import java.lang.reflect.RecordComponent;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

import org.jspecify.annotations.Nullable;
import org.springframework.objenesis.SpringObjenesis;
import org.springframework.util.ClassUtils;

import cherry.sidedoor.record.ObjectFields;

/**
 * クラスと項目の値から、オブジェクトを作る。
 *
 * <p>記録が項目を直に読むのと逆に、項目へ直に入れる。コンストラクタや setter の作りによらず、記録したものと同じ内容のオブジェクトを
 * 作るためである。レコードの項目には入れられないので、標準のコンストラクタを使う。
 */
final class ObjectMaker {

    private final @Nullable ClassLoader classLoader;

    private final ValueConverter valueConverter;

    private final SpringObjenesis objenesis = new SpringObjenesis();

    ObjectMaker(@Nullable ClassLoader classLoader, ValueConverter valueConverter) {
        this.classLoader = classLoader;
        this.valueConverter = valueConverter;
    }

    /**
     * オブジェクトを作る。
     *
     * @param values 項目の名前と値。書かない項目は、クラスの作りどおりの初めの値になる
     * @throws MisuseException 作れないとき
     */
    Object make(String className, Map<?, ?> values) {
        Class<?> type = resolve(className);
        // 親のクラスにも同じ名前の項目があれば、子のほうに入れる。
        Map<String, Field> fields = new LinkedHashMap<>();
        ObjectFields.of(type).fields().forEach(field -> fields.put(field.getName(), field));
        for (Object name : values.keySet()) {
            if (!(name instanceof String) || !fields.containsKey(name)) {
                throw new MisuseException("%s に項目 %s はありません(%s)".formatted(className, name,
                        String.join("、", fields.keySet())));
            }
        }
        try {
            return type.isRecord() ? makeRecord(type, fields, values) : makeObject(type, fields, values);
        } catch (InvocationTargetException e) {
            throw new MisuseException("%s を作れません: %s".formatted(className, e.getTargetException()), e);
        } catch (ReflectiveOperationException | LinkageError | RuntimeException e) {
            if (e instanceof MisuseException misuse) {
                throw misuse;
            }
            throw new MisuseException("%s を作れません: %s".formatted(className, e), e);
        }
    }

    private Class<?> resolve(String className) {
        Class<?> type;
        try {
            type = ClassUtils.forName(className, classLoader);
        } catch (ClassNotFoundException | LinkageError e) {
            throw new MisuseException("クラスが見つかりません: " + className, e);
        }
        if (type.isInterface() || type.isArray() || type.isPrimitive() || type.isEnum()
                || Modifier.isAbstract(type.getModifiers())) {
            throw new MisuseException("%s は、make で作れません(クラスかレコードを指定してください)".formatted(className), null);
        }
        return type;
    }

    private Object makeRecord(Class<?> type, Map<String, Field> fields, Map<?, ?> values)
            throws ReflectiveOperationException {
        RecordComponent[] components = type.getRecordComponents();
        List<@Nullable Object> arguments = new ArrayList<>();
        for (RecordComponent component : components) {
            String name = component.getName();
            Field field = fields.get(name);
            if (field == null) {
                throw new MisuseException("%s の項目 %s を調べられません".formatted(type.getName(), name), null);
            }
            arguments.add(values.containsKey(name) || !field.getType().isPrimitive()
                    ? convert(values.get(name), field, type)
                    : Array.get(Array.newInstance(field.getType(), 1), 0));
        }
        Constructor<?> constructor = type.getDeclaredConstructor(
                Stream.of(components).map(RecordComponent::getType).toArray(Class<?>[]::new));
        constructor.setAccessible(true);
        return constructor.newInstance(arguments.toArray());
    }

    private Object makeObject(Class<?> type, Map<String, Field> fields, Map<?, ?> values)
            throws ReflectiveOperationException {
        Object made = instantiate(type);
        for (Field field : fields.values()) {
            if (values.containsKey(field.getName())) {
                field.set(made, convert(values.get(field.getName()), field, type));
            }
        }
        return made;
    }

    /** 引数のないコンストラクタがあれば使う。JPA のエンティティは必ず持つ。 */
    private Object instantiate(Class<?> type) throws ReflectiveOperationException {
        Constructor<?> constructor = Stream.of(type.getDeclaredConstructors())
                .filter(each -> each.getParameterCount() == 0).findFirst().orElse(null);
        if (constructor == null) {
            return objenesis.newInstance(type, false);
        }
        constructor.setAccessible(true);
        return constructor.newInstance();
    }

    private @Nullable Object convert(@Nullable Object value, Field field, Class<?> owner) {
        try {
            return valueConverter.convert(value, field, owner);
        } catch (RuntimeException e) {
            throw new MisuseException("%s の項目 %s: %s".formatted(owner.getName(), field.getName(), e.getMessage()), e);
        }
    }
}
