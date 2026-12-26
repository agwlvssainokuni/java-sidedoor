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
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CompletionStage;
import java.util.stream.Stream;

import org.jspecify.annotations.Nullable;
import org.springframework.objenesis.SpringObjenesis;
import org.springframework.util.ClassUtils;

import cherry.sidedoor.value.ObjectFields;

/**
 * クラスと項目の値や、元のオブジェクトと変える項目の値から、オブジェクトを作る。
 *
 * <p>記録が項目を直に読むのと逆に、項目へ直に入れる。コンストラクタや setter の作りによらず、記録したものと同じ内容のオブジェクトを
 * 作るためである。レコードの項目には入れられないので、標準のコンストラクタを使う。
 */
final class ObjectMaker {

    private final @Nullable ClassLoader classLoader;

    private final ValueConverter valueConverter;

    private final OpenFields openFields;

    private final SpringObjenesis objenesis = new SpringObjenesis();

    ObjectMaker(@Nullable ClassLoader classLoader, ValueConverter valueConverter) {
        this.classLoader = classLoader;
        this.valueConverter = valueConverter;
        this.openFields = new OpenFields(valueConverter);
    }

    /**
     * オブジェクトを作る。
     *
     * @param values 項目の名前と値。書かない項目は、クラスの作りどおりの初めの値になる
     * @throws MisuseException 作れないとき
     */
    Object make(String className, Map<?, ?> values) {
        return create(resolve(className), null, values);
    }

    /**
     * 一部の項目だけが違う、同じクラスのオブジェクトを作る。元のオブジェクトは変えない。
     *
     * @param changes 変える項目の名前と値。書かない項目は、元のオブジェクトと同じ値(中身までは写さず、同じオブジェクト)になる
     * @throws MisuseException 作れないとき
     */
    Object copy(Object source, Map<?, ?> changes) {
        if (!ObjectFields.isObject(source)) {
            throw new MisuseException("%s は、copy で写せません。%s".formatted(source.getClass().getTypeName(), hint(source)));
        }
        return create(source.getClass(), source, changes);
    }

    private static String hint(Object source) {
        if (source instanceof Optional || source instanceof Stream) {
            return "proceed().map(each => copy(each, {…})) のように、中の値を写してください";
        }
        if (source instanceof Collection || source.getClass().isArray()) {
            return "Array.from(proceed()).map(each => copy(each, {…})) のように、中の値を1つずつ写してください";
        }
        if (source instanceof CompletionStage) {
            return "proceed().thenApply(each => copy(each, {…})) のように、中の値を写してください";
        }
        if (source.getClass().getName().contains("$HibernateProxy")) {
            return "Java.type(\"org.hibernate.Hibernate\").unproxy(値) で、プロキシの中のエンティティを渡してください";
        }
        return "写せるのは、アプリのクラスかレコードのオブジェクトです(JDK のクラスを継承したものは写せません)";
    }

    /** @param source 書かない項目の値の、写し元。なければ null */
    private Object create(Class<?> type, @Nullable Object source, Map<?, ?> values) {
        String className = type.getName();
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
            return type.isRecord() ? createRecord(type, source, fields, values)
                    : createObject(type, source, fields, values);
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

    private Object createRecord(Class<?> type, @Nullable Object source, Map<String, Field> fields, Map<?, ?> values)
            throws ReflectiveOperationException {
        RecordComponent[] components = type.getRecordComponents();
        List<@Nullable Object> arguments = new ArrayList<>();
        for (RecordComponent component : components) {
            String name = component.getName();
            Field field = fields.get(name);
            if (field == null) {
                throw new MisuseException("%s の項目 %s を調べられません".formatted(type.getName(), name), null);
            }
            if (values.containsKey(name)) {
                arguments.add(convert(values.get(name), field, type, source));
            } else if (source != null) {
                arguments.add(field.get(source));
            } else {
                arguments.add(field.getType().isPrimitive()
                        ? Array.get(Array.newInstance(field.getType(), 1), 0) : convert(null, field, type, null));
            }
        }
        Constructor<?> constructor = type.getDeclaredConstructor(
                Stream.of(components).map(RecordComponent::getType).toArray(Class<?>[]::new));
        constructor.setAccessible(true);
        return constructor.newInstance(arguments.toArray());
    }

    private Object createObject(Class<?> type, @Nullable Object source, Map<String, Field> fields, Map<?, ?> values)
            throws ReflectiveOperationException {
        Object made = source == null ? instantiate(type) : copyFields(source, values);
        for (Field field : fields.values()) {
            if (values.containsKey(field.getName())) {
                field.set(made, convert(values.get(field.getName()), field, type, source));
            }
        }
        return made;
    }

    /**
     * コンストラクタを動かさずに、すべての項目を写す。親のクラスの、子と同じ名前の項目も写す。
     *
     * @param values 変える項目の名前と値。読み込んでいないかもしれない項目でも、これにあれば写せる
     */
    private Object copyFields(Object source, Map<?, ?> values) throws IllegalAccessException {
        ObjectFields all = ObjectFields.of(source.getClass());
        Object made = objenesis.newInstance(source.getClass(), false);
        List<String> unloaded = new ArrayList<>();
        for (Field field : all.fields()) {
            Object value = field.get(source);
            if (!values.containsKey(field.getName()) && all.isUnloaded(source, field, value)) {
                unloaded.add(field.getName());
            }
            field.set(made, value);
        }
        for (Field field : all.synthetic()) {
            field.set(made, field.get(source));
        }
        if (!unloaded.isEmpty()) {
            throw new MisuseException("%s に、まだ読み込んでいないかもしれない項目があるので写せません(%s)。これらの値も書いてください"
                    .formatted(source.getClass().getName(), String.join("、", unloaded)));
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

    private @Nullable Object convert(@Nullable Object value, Field field, Class<?> owner, @Nullable Object source)
            throws IllegalAccessException {
        try {
            Object adapted = source != null && OpenFields.isOpen(field, owner)
                    ? openFields.adapt(value, field.get(source)) : value;
            return valueConverter.convert(adapted, field, owner);
        } catch (RuntimeException e) {
            throw new MisuseException("%s の項目 %s: %s".formatted(owner.getName(), field.getName(), e.getMessage()), e);
        }
    }
}
