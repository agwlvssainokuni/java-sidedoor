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

import cherry.sidedoor.value.SecretMask.Scope;
import cherry.sidedoor.value.ValueSnapshot.Entries;
import cherry.sidedoor.value.ValueSnapshot.Entry;
import cherry.sidedoor.value.ValueSnapshot.Fields;
import cherry.sidedoor.value.ValueSnapshot.Items;
import cherry.sidedoor.value.ValueSnapshot.Null;
import cherry.sidedoor.value.ValueSnapshot.Omitted;
import cherry.sidedoor.value.ValueSnapshot.OptionalValue;
import cherry.sidedoor.value.ValueSnapshot.Scalar;

/** 1つの値の写しを作る。{@link SummaryWriter} と同じく、アプリやフレームワークのクラスのメソッドは、間接にも呼ばない。 */
final class SnapshotReader {

    /** {@link SecretMask} は、この長さまでを調べて、写しに残るハッシュ値を見つける。 */
    static final int MAX_STRING = 10_000;

    /** Base64 にすると {@link #MAX_STRING} になる長さ。 */
    private static final int MAX_BYTES = MAX_STRING / 4 * 3;

    /** 引数の {@code byte[]} の上限。スクリプトの条件に書くので、ハッシュ値や識別子が収まればよい。 */
    private static final int MAX_ARGUMENT_BYTES = 256;

    private static final int MAX_ITEMS = 1_000;

    private static final int MAX_DEPTH = 10;

    /** 1つの項目の大きさの上限。ロガーのように、多くのものにつながる項目のために、全体を写せなくならないようにする。 */
    private static final int MAX_FIELD = 1_000;

    /** 目印のために読むときの、入れ子の深さの上限。 */
    private static final int MAX_DIGEST_DEPTH = 50;

    /** 上限の何倍まで調べるか。写さないことにした項目を調べる手間も、これで抑える。 */
    private static final int MAX_EFFORT = 10;

    /** この文字数ごとに、値1つ分の大きさと数える。 */
    private static final int CHARACTERS_PER_VALUE = 32;

    private final SecretMask mask;

    private final Limits limits;

    /** 写せない値の、目印の作り方。目印が要らなければ null。 */
    private final @Nullable Digests digests;

    private int limit;

    private int size;

    /** あと、いくつの値を調べてよいか。 */
    private long effort;

    /** 写している途中の、外側の値。循環を見つけるために使う。 */
    private final Set<Object> ancestors = Collections.newSetFromMap(new IdentityHashMap<>());

    /**
     * 1つの文字列、並び、項目の、大きさの上限と、入れ子の深さの上限。
     *
     * @param digesting 写しは残さず、目印だけを作るか
     */
    private record Limits(boolean digesting, int string, int bytes, int items, int field, int depth) {

        private static final Limits SNAPSHOT = new Limits(false, MAX_STRING, MAX_BYTES, MAX_ITEMS, MAX_FIELD, MAX_DEPTH);

        /** 中身を残さないので、全体の上限に収まる限り読む。 */
        static Limits digest(int limit) {
            int string = limit * CHARACTERS_PER_VALUE;
            return new Limits(true, string, string / 4 * 3, limit, limit, MAX_DIGEST_DEPTH);
        }
    }

    /** 写しを残さない値の、目印を作るもの。 */
    interface Digests {

        /**
         * 目印を作る。
         *
         * @param ancestors 値を含む、外側の値
         * @return 中身を見られなければ null
         */
        @Nullable ValueDigest of(Object value, Scope scope, Set<Object> ancestors);
    }

    /** @param limit 含む値の数の上限。長い文字列は、長さに応じて数える */
    SnapshotReader(SecretMask mask, int limit) {
        this(mask, limit, null);
    }

    SnapshotReader(SecretMask mask, int limit, @Nullable Digests digests) {
        this(mask, limit, (long) limit * MAX_EFFORT, Limits.SNAPSHOT, digests);
    }

    private SnapshotReader(SecretMask mask, int limit, long effort, Limits limits, @Nullable Digests digests) {
        this.mask = mask;
        this.limit = limit;
        this.effort = effort;
        this.limits = limits;
        this.digests = digests;
    }

    /** 写しは残さず、目印を作るために読むもの。大きな値でも時間がかからないよう、上限までしか調べない。 */
    static SnapshotReader forDigest(SecretMask mask, int limit, Set<Object> ancestors) {
        SnapshotReader reader = new SnapshotReader(mask, limit, limit, Limits.digest(limit), (_, _, _) -> null);
        reader.ancestors.addAll(ancestors);
        return reader;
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

    /** 項目の値の写し方。 */
    private interface FieldReading {

        ValueSnapshot read(@Nullable Object value, Scope scope) throws IllegalAccessException;
    }

    /** ここまでに写した大きさ。 */
    int size() {
        return size;
    }

    /** あと、いくつの値を調べられたか。 */
    long effort() {
        return Math.max(effort, 0);
    }

    /** 値を写す。例外を投げない。 */
    ValueSnapshot read(@Nullable Object value, Scope scope) {
        return digested(guard(value, () -> value(value, scope)), value, scope);
    }

    /** 写せなかった値に、中身が同じかどうかを比べるための目印を付ける。 */
    private ValueSnapshot digested(ValueSnapshot snapshot, @Nullable Object value, Scope scope) {
        return digests != null && value != null && snapshot instanceof Omitted omitted && omitted.isUnknown()
                ? new Omitted(omitted.reason(), null, digests.of(value, scope, ancestors)) : snapshot;
    }

    /**
     * 引数を写す。null と標準の1つの値のほかは、アプリやフレームワークのクラスのオブジェクトだけを写し、その項目の値の中は
     * たどらない。ただし、メールアドレスの型のように、標準の値を1つだけ包んだものは写す。例外を投げない。
     */
    ValueSnapshot readArgument(@Nullable Object value, Scope scope) {
        return guard(value, () -> {
            if (value == null || !ObjectFields.isObject(value)) {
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
        if (ancestors.size() >= limits.depth()) {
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
        if (value == null || !ObjectFields.isWrapper(value)) {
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
        if (value instanceof String string && string.length() > limits.string()) {
            throw new UnreadableException("String(%d文字)".formatted(string.length()));
        }
        checkBytes(value, limits.bytes());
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
            checkCount(kind, collection.size(), limits.items());
            List<ValueSnapshot> items = new ArrayList<>(collection.size());
            for (Object item : collection) {
                items.add(element(item, scope));
            }
            return new Items(kind, items);
        }
        if (JdkValues.isMap(value)) {
            Map<?, ?> map = (Map<?, ?>) value;
            checkCount("Map", map.size(), limits.items());
            List<Entry> entries = new ArrayList<>(map.size());
            for (Map.Entry<?, ?> entry : map.entrySet()) {
                entries.add(new Entry(element(entry.getKey(), Scope.SHAPE),
                        element(entry.getValue(), mask.entryScope(entry.getKey(), scope))));
            }
            return new Entries(entries, JdkValues.isCaseInsensitive(value));
        }
        if (type.isArray()) {
            int length = Array.getLength(value);
            checkCount(TypeNames.of(type), length, limits.items());
            List<ValueSnapshot> items = new ArrayList<>(length);
            for (int i = 0; i < length; i++) {
                items.add(element(Array.get(value, i), scope));
            }
            return new Items(TypeNames.of(type), items);
        }
        if (!ObjectFields.isObject(value)) {
            return opaque(value);
        }
        return fields(value, scope, this::value);
    }

    /** 同じ値を組み立て直せないので、写さない。目印だけを作るときは、文字列で比べられればよい。 */
    private Scalar opaque(Object value) {
        String text = limits.digesting() ? JdkValues.exactText(value) : null;
        if (text == null || text.length() > limits.string()) {
            throw new UnreadableException(TypeNames.of(value.getClass()));
        }
        return new Scalar(value.getClass(), text);
    }

    /**
     * 並びの要素を隠すときは、並びの全体を写さない。隠した値の印は、並びの全体を表さないので残さない。写しを残さず、目印だけを作るとき
     * は、印を中身とみなす。
     */
    private ValueSnapshot element(@Nullable Object value, Scope scope) throws IllegalAccessException {
        try {
            return value(value, scope);
        } catch (SecretException e) {
            if (limits.digesting()) {
                return e.omitted();
            }
            throw new UnreadableException(Omitted.SECRET);
        }
    }

    private static void checkBytes(Object value, int limit) {
        if (value instanceof byte[] bytes) {
            checkCount("byte[]", bytes.length, limit);
        }
    }

    /** 大きな並びは、読み始める前に断る。 */
    private static void checkCount(String kind, int count, int limit) {
        if (count > limit) {
            throw new UnreadableException("%s(%d件)".formatted(kind, count));
        }
    }

    private Fields fields(Object value, Scope scope, FieldReading reading) throws IllegalAccessException {
        ObjectFields objectFields = ObjectFields.of(value.getClass());
        Map<String, ValueSnapshot> values = new LinkedHashMap<>();
        Iterator<Scope> scopes = mask.fieldScopes(value.getClass(), scope).iterator();
        for (Field field : objectFields.fields()) {
            ValueSnapshot hidden = values.put(field.getName(),
                    field(value, objectFields, field, scopes.next(), reading));
            if (hidden != null) {
                values.put(Fields.HIDDEN + field.getName(), new Omitted("同じ名前の項目があります", null,
                        digests == null ? null : ValueDigest.of(hidden)));
            }
        }
        return new Fields(value.getClass(), values);
    }

    /** 写せない項目があっても、ほかの項目は写す。 */
    private ValueSnapshot field(Object owner, ObjectFields objectFields, Field field, Scope scope, FieldReading reading)
            throws IllegalAccessException {
        Object value = field.get(owner);
        if (objectFields.isUnloaded(owner, field, value)) {
            return unloaded("読み込んでいない可能性があります");
        }
        int sizeBefore = size;
        int limitBefore = limit;
        limit = Math.min(limit, size + limits.field());
        try {
            return reading.read(value, scope);
        } catch (TooLargeException e) {
            if (limit == limitBefore || effort < 0) {
                throw e;
            }
            size = sizeBefore;
            return digested(e.omitted(), value, scope);
        } catch (UnreadableException e) {
            size = sizeBefore;
            Omitted omitted = e.omitted();
            return value != null && TypeNames.isLazy(value.getClass()) ? unloaded(omitted.reason())
                    : digested(omitted, value, scope);
        } catch (RuntimeException | LinkageError e) {
            size = sizeBefore;
            return failed(value, e);
        } finally {
            limit = limitBefore;
        }
    }

    /**
     * 項目にある、遅延読込みの関連など。多くのエンティティがいつも持ち、その時点の値には入っていないので、中身が分からないことに
     * しない。そうしないと、ほとんどの呼出しが、比べられないものになる。
     */
    private Omitted unloaded(String reason) {
        return new Omitted(reason, null, digests == null ? null : ValueDigest.UNLOADED);
    }
}
