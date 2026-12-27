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

import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Stream;

import org.jspecify.annotations.Nullable;

/**
 * 値の写し。同じ値を後から組み立てるために使う。元の値への参照は持たない。
 *
 * <p>写せない部分は {@link Omitted} とする。これが現れるのは、全体か、{@link Fields} の項目だけである。並びの要素などを写せないときは、
 * 黙って要素を減らさないよう、並びの全体を写せないものとする。
 */
public sealed interface ValueSnapshot {

    /** 値を、大きさの上限を設けず、何も隠さずに写す。例外を投げない。 */
    static ValueSnapshot of(@Nullable Object value) {
        return new SnapshotReader(SecretMask.NONE, Integer.MAX_VALUE).read(value, SecretMask.Scope.SHAPE);
    }

    /** 例外の、メッセージのほかの内容を、何も隠さずに写す。例外を投げない。 */
    static ValueSnapshot ofThrown(Throwable thrown) {
        return new SnapshotReader(SecretMask.NONE, Integer.MAX_VALUE).readThrown(thrown);
    }

    /** 人が読むための、種類の名前。 */
    String kind();

    /** メールアドレスの型のように、値を1つだけ包んだオブジェクトなら、中の値。ほかは自身。 */
    default ValueSnapshot unwrapped() {
        return this instanceof Fields(var _, var values) && values.size() == 1 ? values.values().iterator().next() : this;
    }

    /**
     * 毎回変わりそうな値を除いた中身が、同じかどうかを比べるための印。
     *
     * @return 中身の分からない部分があれば null
     */
    default @Nullable String stableMark() {
        ValueDigest digest = ValueDigest.of(this);
        return digest == null ? null : String.valueOf(digest.stable());
    }

    /** 写しを捨てたもの。中身が同じかどうかだけは、比べられるようにする。 */
    default ValueSnapshot discarded(String reason) {
        return this instanceof Omitted ? this : new Omitted(reason, null, ValueDigest.of(this));
    }

    /**
     * 写せない部分と、その場所。
     *
     * @param path 全体なら空文字
     */
    record Omission(String path, Omitted value) {
    }

    /**
     * 写しの中の、写せない部分を、前から順に挙げる。マップのキーの中は見ない。
     *
     * @param path この写しの場所。全体なら空文字
     * @param key マップの要素の場所を表す、キーの示し方
     */
    static Stream<Omission> omissions(String path, ValueSnapshot value, Function<ValueSnapshot, String> key) {
        return switch (value) {
            case Omitted omitted -> Stream.of(new Omission(path, omitted));
            case OptionalValue(var _, var content) -> content == null ? Stream.empty() : omissions(path, content, key);
            case Items(var _, var items) -> items.stream().flatMap(item -> omissions(path + "[]", item, key));
            case Entries entries -> entries.entries().stream()
                    .flatMap(entry -> omissions(path + "[" + key.apply(entry.key()) + "]", entry.value(), key));
            case Fields(var _, var values) -> values.entrySet().stream()
                    .flatMap(field -> omissions(join(path, field.getKey()), field.getValue(), key));
            case Null _, Scalar _ -> Stream.empty();
        };
    }

    /** オブジェクトの項目の場所。 */
    static String join(String path, String name) {
        return path.isEmpty() ? name : path + "." + name;
    }

    /** null。 */
    record Null() implements ValueSnapshot {

        @Override
        public String kind() {
            return "null";
        }
    }

    /**
     * 標準の、1つの値を表すもの(数値、文字列、日時など)と列挙型。{@code byte[]} も、ハッシュ値や文書のように、まとまって1つの値を
     * 表すことが多いので含める。
     *
     * @param text 値を正確に表す文字列。列挙型は定数の名前、{@code Date} と {@code Timestamp} は {@code Instant} の表記。
     *     {@code java.sql} の日付と時刻は、日付だけ・時刻だけで表せなければミリ秒。{@code byte[]} は Base64
     */
    record Scalar(Class<?> type, String text) implements ValueSnapshot {

        @Override
        public String kind() {
            return TypeNames.of(type);
        }
    }

    /**
     * {@code Optional}、{@code OptionalInt} など。
     *
     * @param content 空なら null
     */
    record OptionalValue(Class<?> type, @Nullable ValueSnapshot content) implements ValueSnapshot {

        @Override
        public String kind() {
            return TypeNames.of(type);
        }
    }

    /**
     * コレクションと配列。
     *
     * @param kind {@code List}、{@code Set}、{@code SequencedSet}(順のある集合)、{@code Collection}、または配列の型の名前
     */
    record Items(String kind, List<ValueSnapshot> items) implements ValueSnapshot {

        /** 要素の位置に意味のないものか。 */
        public boolean isSet() {
            return kind.equals("Set") || kind.equals("SequencedSet");
        }
    }

    /**
     * マップ。
     *
     * @param caseInsensitive キーの大文字と小文字を区別しないか
     */
    record Entries(List<Entry> entries, boolean caseInsensitive) implements ValueSnapshot {

        @Override
        public String kind() {
            return "Map";
        }
    }

    record Entry(ValueSnapshot key, ValueSnapshot value) {
    }

    /** アプリやフレームワークのクラスのオブジェクトと、その項目。 */
    record Fields(Class<?> type, Map<String, ValueSnapshot> values) implements ValueSnapshot {

        static final String HIDDEN = "(親クラスの)";

        /** 親のクラスにも同じ名前の項目があるか。あれば、取得メソッドがどちらの値を返すのか分からない。 */
        public boolean isHiding(String name) {
            return values.containsKey(HIDDEN + name);
        }

        @Override
        public String kind() {
            return TypeNames.of(type);
        }
    }

    /**
     * 写せないもの。
     *
     * @param mark 隠した値の、同じ値かどうかを比べるための印。ほかの理由で写せないときや、並びの一部だけを隠すときは null
     * @param digest 隠した値のほかの、中身が同じかどうかを比べるための目印。記録した戻り値にだけ付け、中身を見られなければ null
     */
    record Omitted(String reason, @Nullable String mark, @Nullable ValueDigest digest) implements ValueSnapshot {

        static final String CIRCULAR = "循環した参照";

        static final String SECRET = "秘密の値なので隠しました。対象アプリの sidedoor.recording.mask で変えられます";

        public Omitted(String reason) {
            this(reason, null);
        }

        Omitted(String reason, @Nullable String mark) {
            this(reason, mark, null);
        }

        /** 秘密の値を隠したか。 */
        public boolean isSecret() {
            return reason.equals(SECRET);
        }

        /** 外側の値への参照なので写さなかったか。どちらもそうなら、同じつながり方をしている。 */
        public boolean isCircular() {
            return reason.equals(CIRCULAR);
        }

        /** ほかの値と、中身が同じかどうかを比べられないか。 */
        boolean isUnknown() {
            return mark == null && digest == null && !isCircular();
        }

        @Override
        public String kind() {
            return reason;
        }
    }
}
