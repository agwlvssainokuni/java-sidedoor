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

import java.lang.reflect.Array;
import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalDouble;
import java.util.OptionalInt;
import java.util.OptionalLong;
import java.util.SequencedSet;
import java.util.Set;

import org.jspecify.annotations.Nullable;

import cherry.sidedoor.record.SecretMask.Scope;
import cherry.sidedoor.record.ValueSnapshot.Entries;
import cherry.sidedoor.record.ValueSnapshot.Entry;
import cherry.sidedoor.record.ValueSnapshot.Fields;
import cherry.sidedoor.record.ValueSnapshot.Items;
import cherry.sidedoor.record.ValueSnapshot.Null;
import cherry.sidedoor.record.ValueSnapshot.Omitted;
import cherry.sidedoor.record.ValueSnapshot.OptionalValue;
import cherry.sidedoor.record.ValueSnapshot.Scalar;

/** 1つの値の写しを作る。{@link SummaryWriter} と同じく、アプリやフレームワークのクラスのメソッドは、間接にも呼ばない。 */
final class SnapshotReader {

    private static final int MAX_STRING = 10_000;

    /** Base64 にすると {@link #MAX_STRING} になる長さ。 */
    private static final int MAX_BYTES = 7_500;

    /** 引数の {@code byte[]} の上限。スクリプトの条件に書くので、ハッシュ値や識別子が収まればよい。 */
    private static final int MAX_ARGUMENT_BYTES = 256;

    private static final int MAX_ITEMS = 1_000;

    private static final int MAX_DEPTH = 10;

    /** 1つの項目の大きさの上限。ロガーのように、多くのものにつながる項目のために、全体を写せなくならないようにする。 */
    private static final int MAX_FIELD = 1_000;

    /** 上限の何倍まで調べるか。写さないことにした項目を調べる手間も、これで抑える。 */
    private static final int MAX_EFFORT = 10;

    /** この文字数ごとに、値1つ分の大きさと数える。 */
    private static final int CHARACTERS_PER_VALUE = 32;

    private final SecretMask mask;

    private int limit;

    private int size;

    /** あと、いくつの値を調べてよいか。 */
    private long effort;

    /** 写している途中の、外側の値。循環を見つけるために使う。 */
    private final Set<Object> ancestors = Collections.newSetFromMap(new IdentityHashMap<>());

    /** @param limit 含む値の数の上限。長い文字列は、長さに応じて数える */
    SnapshotReader(SecretMask mask, int limit) {
        this.mask = mask;
        this.limit = limit;
        this.effort = (long) limit * MAX_EFFORT;
    }

    /** 写せない値に当たった。最も近い項目か、なければ全体を、写せないものとする。 */
    private static class UnreadableException extends RuntimeException {

        private static final long serialVersionUID = 1L;

        UnreadableException(String reason) {
            super(reason, null, false, false);
        }

        Omitted omitted() {
            return new Omitted(String.valueOf(getMessage()));
        }
    }

    /** 上限を超えた。1つの項目の上限でなければ、残りの項目も写せないので、全体を写せないものとする。 */
    private static final class TooLargeException extends UnreadableException {

        private static final long serialVersionUID = 1L;

        TooLargeException() {
            super("大きすぎます");
        }
    }

    /** 隠す値に当たった。 */
    private static final class SecretException extends UnreadableException {

        private static final long serialVersionUID = 1L;

        private final String mark;

        SecretException(String mark) {
            super(Omitted.SECRET);
            this.mark = mark;
        }

        @Override
        Omitted omitted() {
            return new Omitted(Omitted.SECRET, mark);
        }
    }

    private interface Reading {

        ValueSnapshot read() throws IllegalAccessException;
    }

    /** 1つの項目の値の写し方。 */
    private interface ValueReading {

        ValueSnapshot read(@Nullable Object value) throws IllegalAccessException;
    }

    /** 項目の値の写し方。 */
    private interface FieldReading {

        ValueSnapshot read(@Nullable Object value, Scope scope) throws IllegalAccessException;
    }

    /** ここまでに写した大きさ。 */
    int size() {
        return size;
    }

    /** 値を写す。例外を投げない。 */
    ValueSnapshot read(@Nullable Object value, Scope scope) {
        return guard(value, () -> value(value, scope));
    }

    /**
     * 引数を写す。null と標準の1つの値のほかは、アプリやフレームワークのクラスのオブジェクトだけを写し、その項目の値の中は
     * たどらない。ただし、メールアドレスの型のように、標準の値を1つだけ包んだものは写す。例外を投げない。
     */
    ValueSnapshot readArgument(@Nullable Object value, Scope scope) {
        return guard(value, () -> {
            if (value == null || !isObject(value)) {
                return single(value, scope);
            }
            checkSecret(value, scope);
            spend(1);
            return fields(value, scope, this::singleOrWrapped);
        });
    }

    /**
     * 例外の、メッセージのほかの内容を写す。例外を投げない。
     *
     * @return 項目の名前には、JDK のクラスが持つものも含む。{@code cause} の値は、原因の例外の型だけを表す
     */
    ValueSnapshot readThrown(Throwable thrown) {
        return guard(thrown, () -> {
            Class<?> type = thrown.getClass();
            Map<String, ValueSnapshot> values = new LinkedHashMap<>(
                    fields(thrown, Scope.SHAPE, this::value).values());
            Throwable cause = thrown.getCause();
            values.putIfAbsent("cause", cause == null ? new Null() : new Scalar(cause.getClass(), ""));
            for (Class<?> parent = type; parent != Throwable.class; parent = parent.getSuperclass()) {
                if (JdkValues.isJdk(parent)) {
                    addJdkFields(thrown, parent, values);
                }
            }
            return new Fields(type, values);
        });
    }

    /** JDK の例外の項目は、直に読めない。よく使われる {@link SQLException} だけは、メソッドで得る。 */
    private void addJdkFields(Throwable thrown, Class<?> type, Map<String, ValueSnapshot> values)
            throws IllegalAccessException {
        if (type.getName().equals("java.sql.SQLException")) {
            SQLException exception = (SQLException) thrown;
            values.put("SQLState", value(exception.getSQLState(), Scope.SHAPE));
            values.put("errorCode", value(exception.getErrorCode(), Scope.SHAPE));
            return;
        }
        for (Field field : type.getDeclaredFields()) {
            // transient の項目は、JDK が内部で使うもの。
            if (!Modifier.isStatic(field.getModifiers()) && !Modifier.isTransient(field.getModifiers())) {
                values.put(field.getName(), new Omitted(TypeNames.of(field.getType())));
            }
        }
    }

    private static ValueSnapshot guard(@Nullable Object value, Reading reading) {
        try {
            return reading.read();
        } catch (UnreadableException e) {
            return e.omitted();
        } catch (Throwable e) {
            return failed(value, e);
        }
    }

    private static Omitted failed(@Nullable Object value, Throwable e) {
        try {
            return new Omitted("%s(%s)".formatted(value == null ? "null" : TypeNames.of(value.getClass()),
                    TypeNames.of(e.getClass())));
        } catch (Throwable failure) {
            return new Omitted("写せません");
        }
    }

    private void spend(int amount) {
        size += amount;
        effort -= amount;
        if (size > limit || effort < 0) {
            throw new TooLargeException();
        }
    }

    private void checkSecret(Object value, Scope scope) throws IllegalAccessException {
        String mark = mask.mark(value, scope);
        if (mark != null) {
            throw new SecretException(mark);
        }
    }

    private ValueSnapshot value(@Nullable Object value, Scope scope) throws IllegalAccessException {
        if (value == null) {
            spend(1);
            return new Null();
        }
        checkSecret(value, scope);
        Scalar scalar = scalar(value);
        if (scalar != null) {
            return scalar;
        }
        spend(1);
        if (ancestors.size() >= MAX_DEPTH) {
            throw new UnreadableException("入れ子が深すぎます");
        }
        if (!ancestors.add(value)) {
            throw new UnreadableException(Omitted.CIRCULAR);
        }
        try {
            return composite(value, scope);
        } finally {
            ancestors.remove(value);
        }
    }

    private ValueSnapshot singleOrWrapped(@Nullable Object value, Scope scope) throws IllegalAccessException {
        if (value == null || !isWrapper(value)) {
            return single(value, scope);
        }
        checkSecret(value, scope);
        spend(1);
        return fields(value, scope, this::single);
    }

    /** null と、標準の1つの値だけを写す。 */
    private ValueSnapshot single(@Nullable Object value, Scope scope) throws IllegalAccessException {
        if (value == null) {
            spend(1);
            return new Null();
        }
        checkSecret(value, scope);
        checkBytes(value, MAX_ARGUMENT_BYTES);
        Scalar scalar = scalar(value);
        if (scalar == null) {
            throw new UnreadableException(TypeNames.of(value.getClass()));
        }
        return scalar;
    }

    private @Nullable Scalar scalar(Object value) {
        if (value instanceof String string && string.length() > MAX_STRING) {
            throw new UnreadableException("String(%d文字)".formatted(string.length()));
        }
        checkBytes(value, MAX_BYTES);
        Scalar scalar = JdkValues.scalar(value);
        if (scalar != null) {
            spend(1 + scalar.text().length() / CHARACTERS_PER_VALUE);
        }
        return scalar;
    }

    private ValueSnapshot composite(Object value, Scope scope) throws IllegalAccessException {
        Class<?> type = value.getClass();
        switch (value) {
            case Optional<?> optional -> {
                return new OptionalValue(type, optional.isEmpty() ? null : value(optional.orElseThrow(), scope));
            }
            case OptionalInt optional -> {
                return new OptionalValue(type, optional.isEmpty() ? null : value(optional.getAsInt(), scope));
            }
            case OptionalLong optional -> {
                return new OptionalValue(type, optional.isEmpty() ? null : value(optional.getAsLong(), scope));
            }
            case OptionalDouble optional -> {
                return new OptionalValue(type, optional.isEmpty() ? null : value(optional.getAsDouble(), scope));
            }
            default -> {
            }
        }
        if (JdkValues.isCollection(value)) {
            Collection<?> collection = (Collection<?>) value;
            String kind = switch (value) {
                case List<?> _ -> "List";
                case SequencedSet<?> _ -> "SequencedSet";
                case Set<?> _ -> "Set";
                default -> "Collection";
            };
            checkCount(kind, collection.size());
            List<ValueSnapshot> items = new ArrayList<>(collection.size());
            for (Object item : collection) {
                items.add(element(item, scope));
            }
            return new Items(kind, items);
        }
        if (JdkValues.isMap(value)) {
            Map<?, ?> map = (Map<?, ?>) value;
            checkCount("Map", map.size());
            List<Entry> entries = new ArrayList<>(map.size());
            for (Map.Entry<?, ?> entry : map.entrySet()) {
                entries.add(new Entry(element(entry.getKey(), Scope.SHAPE),
                        element(entry.getValue(), mask.entryScope(entry.getKey(), scope))));
            }
            return new Entries(entries);
        }
        if (type.isArray()) {
            int length = Array.getLength(value);
            checkCount(TypeNames.of(type), length);
            List<ValueSnapshot> items = new ArrayList<>(length);
            for (int i = 0; i < length; i++) {
                items.add(element(Array.get(value, i), scope));
            }
            return new Items(TypeNames.of(type), items);
        }
        if (!isObject(value)) {
            throw new UnreadableException(TypeNames.of(type));
        }
        return fields(value, scope, this::value);
    }

    /** 並びの要素を隠すときは、並びの全体を写さない。隠した値の印は、並びの全体を表さないので残さない。 */
    private ValueSnapshot element(@Nullable Object value, Scope scope) throws IllegalAccessException {
        try {
            return value(value, scope);
        } catch (SecretException e) {
            throw new UnreadableException(Omitted.SECRET);
        }
    }

    /** 項目を読めば内容が分かる、アプリやフレームワークのクラスのオブジェクトか。 */
    static boolean isObject(Object value) {
        Class<?> type = value.getClass();
        return !(value instanceof Collection || value instanceof Map || type.isArray() || JdkValues.isJdk(type)
                || TypeNames.isOpaque(type) || extendsJdk(type));
    }

    /** 値を1つだけ包んだオブジェクトか。 */
    static boolean isWrapper(Object value) {
        return isObject(value) && ObjectFields.of(value.getClass()).fields().size() == 1;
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

    /** 大きな並びは、読み始める前に断る。 */
    private static void checkCount(String kind, int count) {
        checkCount(kind, count, MAX_ITEMS);
    }

    private static void checkBytes(Object value, int limit) {
        if (value instanceof byte[] bytes) {
            checkCount("byte[]", bytes.length, limit);
        }
    }

    private static void checkCount(String kind, int count, int limit) {
        if (count > limit) {
            throw new UnreadableException("%s(%d件)".formatted(kind, count));
        }
    }

    private Fields fields(Object value, Scope scope, FieldReading reading) throws IllegalAccessException {
        ObjectFields objectFields = ObjectFields.of(value.getClass());
        boolean mayBeUnloaded = objectFields.mayBeUnloaded(value);
        Map<String, ValueSnapshot> values = new LinkedHashMap<>();
        Iterator<Scope> scopes = mask.fieldScopes(value.getClass(), scope).iterator();
        for (Field field : objectFields.fields()) {
            Scope fieldScope = scopes.next();
            ValueSnapshot hidden = values.put(field.getName(),
                    field(value, field, mayBeUnloaded, each -> reading.read(each, fieldScope)));
            if (hidden != null) {
                values.put(Fields.HIDDEN + field.getName(), new Omitted("同じ名前の項目があります"));
            }
        }
        return new Fields(value.getClass(), values);
    }

    /** 写せない項目があっても、ほかの項目は写す。 */
    private ValueSnapshot field(Object owner, Field field, boolean mayBeUnloaded, ValueReading reading)
            throws IllegalAccessException {
        Object value = field.get(owner);
        if (mayBeUnloaded && SummaryWriter.isDefault(field, value)) {
            return new Omitted("読み込んでいない可能性があります");
        }
        int sizeBefore = size;
        int limitBefore = limit;
        limit = Math.min(limit, size + MAX_FIELD);
        try {
            return reading.read(value);
        } catch (TooLargeException e) {
            if (limit == limitBefore || effort < 0) {
                throw e;
            }
            size = sizeBefore;
            return e.omitted();
        } catch (UnreadableException e) {
            size = sizeBefore;
            return e.omitted();
        } catch (RuntimeException | LinkageError e) {
            size = sizeBefore;
            return failed(value, e);
        } finally {
            limit = limitBefore;
        }
    }
}
