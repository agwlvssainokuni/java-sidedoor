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
import java.util.Collection;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.IntConsumer;

import org.jspecify.annotations.Nullable;

import cherry.sidedoor.record.SecretMask.Scope;

/** 1つの値を、短い文字列に要約する。形は {@code docs/architecture.md} の「呼出しの記録と比較」に示す。 */
final class SummaryWriter {

    private static final int MAX_LENGTH = 500;

    private static final int MAX_STRING = 100;

    private static final int MAX_ITEMS = 10;

    private static final int MAX_FIELDS = 20;

    /** 要素を並べる、コレクションの入れ子の深さ。これより内側は件数だけを示す。 */
    private static final int MAX_NESTING = 2;

    static final String ELLIPSIS = "…";

    private final StringBuilder text = new StringBuilder();

    private final SecretMask mask;

    private boolean stopped;

    private SummaryWriter(SecretMask mask) {
        this.mask = mask;
    }

    static String summarize(@Nullable Object value, SecretMask mask, Scope scope) {
        SummaryWriter writer = new SummaryWriter(mask);
        writer.append(value, 0, scope);
        return writer.finish();
    }

    /** 長い文字列を、切ったことが分かるように切る。 */
    static String limit(String value, int length) {
        return value.length() <= length ? value : cut(value, length) + ELLIPSIS;
    }

    /** 引用符で囲む。切ることはしない。 */
    static String quote(String value) {
        SummaryWriter writer = new SummaryWriter(SecretMask.NONE);
        writer.text.append('"');
        writer.appendEscaped(value);
        return writer.text.append('"').toString();
    }

    /** 途中から切り出す。前や後ろを切ったことが分かるようにする。 */
    static String excerpt(String value, int start, int length) {
        if (start == 0) {
            return limit(value, length);
        }
        int from = Character.isLowSurrogate(value.charAt(start)) ? start - 1 : start;
        return ELLIPSIS + limit(value.substring(from), length);
    }

    private String finish() {
        if (text.length() <= MAX_LENGTH && !stopped) {
            return text.toString();
        }
        return cut(text, Math.min(text.length(), MAX_LENGTH)) + ELLIPSIS;
    }

    /** これ以上書いても切られるか。 */
    private boolean isFull() {
        stopped |= text.length() > MAX_LENGTH;
        return stopped;
    }

    private interface Writing {

        void write(Object value) throws IllegalAccessException;
    }

    /**
     * 値を書く。
     *
     * @param nesting コレクションの入れ子の深さ
     */
    private void append(@Nullable Object value, int nesting, Scope scope) {
        append(value, nonNull -> {
            if (!appendMark(nonNull, scope)) {
                appendDetail(nonNull, nesting, scope);
            }
        });
    }

    /** 項目の値を書く。標準の型でなければ、型の名前だけにする。 */
    private void appendBrief(@Nullable Object value, Scope scope) {
        append(value, nonNull -> {
            if (!appendMark(nonNull, scope) && !appendScalar(nonNull)) {
                text.append(brief(nonNull, scope));
            }
        });
    }

    /** 隠す値なら、代わりの印を書く。隠さなければ、何も書かずに false を返す。 */
    private boolean appendMark(Object value, Scope scope) throws IllegalAccessException {
        String mark = mask.mark(value, scope);
        if (mark != null) {
            text.append(mark);
        }
        return mark != null;
    }

    /** 書けない値は、その部分だけを、書けなかった理由に置き換える。 */
    private void append(@Nullable Object value, Writing writing) {
        if (value == null) {
            text.append("null");
            return;
        }
        int start = text.length();
        try {
            writing.write(value);
        } catch (Throwable e) {
            text.setLength(start);
            text.append(TypeNames.of(value.getClass()))
                    .append("(要約できません: ").append(TypeNames.of(e.getClass())).append(')');
        }
    }

    private void appendDetail(Object value, int nesting, Scope scope) throws IllegalAccessException {
        if (appendScalar(value)) {
            return;
        }
        Class<?> type = value.getClass();
        if (value instanceof Optional<?> optional) {
            text.append("Optional[");
            append(optional.orElseThrow(), nesting, scope);
            text.append(']');
        } else if (isContainer(value) && nesting >= MAX_NESTING) {
            text.append(brief(value, scope));
        } else if (JdkValues.isCollection(value)) {
            Collection<?> collection = (Collection<?>) value;
            Iterator<?> iterator = collection.iterator();
            appendItems('[', ']', collection.size(), _ -> append(iterator.next(), nesting + 1, scope));
        } else if (JdkValues.isMap(value)) {
            Map<?, ?> map = (Map<?, ?>) value;
            Iterator<? extends Map.Entry<?, ?>> iterator = map.entrySet().iterator();
            appendItems('{', '}', map.size(), _ -> {
                Map.Entry<?, ?> entry = iterator.next();
                append(entry.getKey(), nesting + 1, Scope.SHAPE);
                text.append('=');
                append(entry.getValue(), nesting + 1, mask.entryScope(entry.getKey(), scope));
            });
        } else if (type.isArray()) {
            appendItems('[', ']', Array.getLength(value), i -> append(Array.get(value, i), nesting + 1, scope));
        } else if (isContainer(value) || TypeNames.isOpaque(type)) {
            text.append(brief(value, scope));
        } else {
            appendObject(value, scope);
        }
    }

    private static boolean isContainer(Object value) {
        return value instanceof Collection || value instanceof Map || value.getClass().isArray();
    }

    private void appendItems(char open, char close, int size, IntConsumer item) {
        text.append(open);
        for (int i = 0; i < Math.min(size, MAX_ITEMS) && !isFull(); i++) {
            text.append(i == 0 ? "" : ", ");
            item.accept(i);
        }
        text.append(size > MAX_ITEMS ? ", " + ELLIPSIS + "(全%d件)".formatted(size) : "").append(close);
    }

    private void appendObject(Object value, Scope scope) throws IllegalAccessException {
        text.append(TypeNames.of(value.getClass()));
        ObjectFields objectFields = ObjectFields.of(value.getClass());
        List<Field> fields = objectFields.fields();
        if (fields.isEmpty()) {
            return;
        }
        List<Scope> scopes = mask.fieldScopes(value.getClass(), scope);
        text.append('{');
        for (int i = 0; i < Math.min(fields.size(), MAX_FIELDS) && !isFull(); i++) {
            Field field = fields.get(i);
            text.append(i == 0 ? "" : ", ").append(field.getName()).append('=');
            Object fieldValue = field.get(value);
            if (objectFields.isUnloaded(value, field, fieldValue)) {
                text.append('?');
            } else {
                appendBrief(fieldValue, scopes.get(i));
            }
        }
        text.append(fields.size() > MAX_FIELDS ? ", " + ELLIPSIS + "(全%d項目)".formatted(fields.size()) : "")
                .append('}');
    }

    /** 中身を持たない値を書く。中身を持つ値なら、何も書かずに false を返す。 */
    private boolean appendScalar(Object value) {
        switch (value) {
            case String string -> appendQuoted(string);
            case StringBuilder builder -> appendQuoted(builder);
            case Character character -> {
                text.append('\'');
                appendEscaped(character.toString());
                text.append('\'');
            }
            case Optional<?> optional when optional.isEmpty() -> text.append("Optional.empty");
            default -> {
                String string = JdkValues.text(value);
                if (string == null) {
                    return false;
                }
                text.append(string);
            }
        }
        return true;
    }

    private void appendQuoted(CharSequence value) {
        boolean tooLong = value.length() > MAX_STRING;
        text.append('"');
        appendEscaped(tooLong ? cut(value, MAX_STRING) : value);
        text.append(tooLong ? ELLIPSIS + "\"(全%d文字)".formatted(value.length()) : "\"");
    }

    private void appendEscaped(CharSequence value) {
        value.chars().forEach(c -> {
            switch (c) {
                case '"', '\\' -> text.append('\\').append((char) c);
                case '\n' -> text.append("\\n");
                case '\r' -> text.append("\\r");
                case '\t' -> text.append("\\t");
                default -> {
                    if (Character.isISOControl(c)) {
                        text.append("\\u%04x".formatted(c));
                    } else {
                        text.append((char) c);
                    }
                }
            }
        });
    }

    /** 中身のある値を、中身に深入りせずに表す。 */
    private String brief(Object value, Scope scope) throws IllegalAccessException {
        if (value instanceof Optional<?> optional) {
            Object content = optional.orElseThrow();
            SummaryWriter writer = new SummaryWriter(mask);
            return "Optional[" + (writer.appendMark(content, scope) || writer.appendScalar(content) ? writer.finish()
                    : brief(content, scope)) + "]";
        }
        if (JdkValues.isCollection(value)) {
            String type = value instanceof List ? "List" : value instanceof Set ? "Set" : "Collection";
            return count(type, ((Collection<?>) value).size());
        }
        if (JdkValues.isMap(value)) {
            return count("Map", ((Map<?, ?>) value).size());
        }
        String name = TypeNames.of(value.getClass());
        return value.getClass().isArray() ? count(name, Array.getLength(value)) : name;
    }

    static String count(String type, int size) {
        return "%s(%d件)".formatted(type, size);
    }

    /** 先頭から切り出す。2つの文字で1つを表すもの(絵文字など)の途中では切らない。 */
    private static String cut(CharSequence value, int length) {
        return value.subSequence(0, Character.isHighSurrogate(value.charAt(length - 1)) ? length - 1 : length)
                .toString();
    }
}
