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

package cherry.sidedoor.stub;

import java.lang.reflect.Modifier;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.net.URI;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.MonthDay;
import java.time.OffsetDateTime;
import java.time.OffsetTime;
import java.time.Period;
import java.time.Year;
import java.time.YearMonth;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.Currency;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import cherry.sidedoor.record.ValueSnapshot;
import cherry.sidedoor.record.ValueSnapshot.Entries;
import cherry.sidedoor.record.ValueSnapshot.Entry;
import cherry.sidedoor.record.ValueSnapshot.Fields;
import cherry.sidedoor.record.ValueSnapshot.Items;
import cherry.sidedoor.record.ValueSnapshot.Null;
import cherry.sidedoor.record.ValueSnapshot.Omitted;
import cherry.sidedoor.record.ValueSnapshot.OptionalValue;
import cherry.sidedoor.record.ValueSnapshot.Scalar;

/**
 * 値の写しを、その値を表す JavaScript の式にする。
 *
 * <p>記録には攻撃用の入力も入りうるので、文字列は必ず {@link #quote}、項目名は {@link #name} を通して書く。
 *
 * @param explicit 標準の型の値を、変換に任せず、Java の型で書くか
 * @param excluded 書かない項目
 * @param direct {@code make} で、項目へ直に値を入れて作るクラス
 */
record ScriptWriter(boolean explicit, Set<Property> excluded, Set<Class<?>> direct) {

    /** 1行に書く長さの目安。 */
    static final int MAX_WIDTH = 80;

    private static final int INDENT = 2;

    private static final Pattern IDENTIFIER = Pattern.compile("[A-Za-z_][A-Za-z0-9_]*");

    private static final Pattern DIGITS = Pattern.compile("[0-9]+");

    private static final Pattern MILLISECONDS = Pattern.compile("-?[0-9]+");

    private static final BigInteger MAX_SAFE_INTEGER = BigInteger.valueOf((1L << 53) - 1);

    /** 数値や真偽値として、そのまま書けるもの。 */
    private static final Set<Class<?>> LITERALS = Set.of(Boolean.class, Byte.class, Short.class, Integer.class,
            Float.class, Double.class);

    /** 文字列から作る、静的メソッドの名前。 */
    private static final Map<Class<?>, String> FACTORIES = Map.ofEntries(
            Map.entry(LocalDate.class, "parse"), Map.entry(LocalTime.class, "parse"),
            Map.entry(LocalDateTime.class, "parse"), Map.entry(OffsetDateTime.class, "parse"),
            Map.entry(OffsetTime.class, "parse"), Map.entry(ZonedDateTime.class, "parse"),
            Map.entry(Instant.class, "parse"), Map.entry(Year.class, "parse"), Map.entry(YearMonth.class, "parse"),
            Map.entry(MonthDay.class, "parse"), Map.entry(Duration.class, "parse"),
            Map.entry(Period.class, "parse"), Map.entry(ZoneId.class, "of"), Map.entry(UUID.class, "fromString"),
            Map.entry(URI.class, "create"), Map.entry(Currency.class, "getInstance"),
            Map.entry(Locale.class, "forLanguageTag"));

    /** ある型の項目。 */
    record Property(Class<?> type, String name) {
    }

    boolean excludes(Class<?> type, String name) {
        return !direct.contains(type) && excluded.stream()
                .anyMatch(property -> property.name().equals(name) && property.type().isAssignableFrom(type));
    }

    /**
     * 式にする。{@link Omitted} は、項目にあるものだけを受け付け、その項目を書かない。
     *
     * @param indent 式を書き始める行の字下げ
     */
    String write(ValueSnapshot value, int indent) {
        return switch (value) {
            case Null _ -> "null";
            case Scalar scalar -> write(scalar);
            case OptionalValue(var _, var content) -> content == null ? "null" : write(content, indent);
            case Items(var _, var items) ->
                group("[", items.stream().map(item -> write(item, indent + INDENT)), "]", indent);
            case Entries(var entries) -> write(entries, indent);
            case Fields(var type, var values) -> {
                String object = group("{", values.entrySet().stream()
                        .filter(field -> !(field.getValue() instanceof Omitted) && !excludes(type, field.getKey()))
                        .map(field -> name(field.getKey()) + ": " + write(field.getValue(), indent + INDENT)), "}",
                        indent);
                yield direct.contains(type) ? "make(" + quote(type.getName()) + ", " + object + ")" : object;
            }
            case Omitted(var reason, var _) -> throw new IllegalArgumentException(reason);
        };
    }

    /** 文字列でないキーと、JavaScript のオブジェクトでは順が変わるキー(整数に見えるもの)は、{@code Map} で書く。 */
    private String write(List<Entry> entries, int indent) {
        boolean literal = entries.stream().allMatch(entry -> entry.key() instanceof Scalar(var type, var text)
                && type == String.class && !DIGITS.matcher(text).matches());
        if (literal) {
            return group("{", entries.stream().map(entry -> name(((Scalar) entry.key()).text()) + ": "
                    + write(entry.value(), indent + INDENT)), "}", indent);
        }
        return "new Map(" + group("[", entries.stream().map(entry -> "[" + write(entry.key(), indent + INDENT) + ", "
                + write(entry.value(), indent + INDENT) + "]"), "]", indent) + ")";
    }

    /** 短ければ1行に、長ければ1つずつ改行して並べる。 */
    private static String group(String open, Stream<String> parts, String close, int indent) {
        List<String> list = parts.toList();
        String line = open + String.join(", ", list) + close;
        if (indent + line.length() <= MAX_WIDTH && line.indexOf('\n') < 0) {
            return line;
        }
        String separator = "\n" + " ".repeat(indent + INDENT);
        return open + separator + String.join("," + separator, list) + "\n" + " ".repeat(indent) + close;
    }

    private String write(Scalar scalar) {
        Class<?> type = scalar.type();
        String text = scalar.text();
        if (LITERALS.contains(type)) {
            return text;
        }
        if (type == Long.class || (type == BigInteger.class && !explicit)) {
            return isSafeInteger(text) ? text : text + "n";
        }
        // 空文字は、文字列のほかには変換できない。
        if (type == byte[].class && text.isEmpty() && !explicit) {
            return "[]";
        }
        return explicit || isDate(type) ? expression(scalar) : quote(text);
    }

    private static boolean isSafeInteger(String text) {
        return new BigInteger(text).abs().compareTo(MAX_SAFE_INTEGER) <= 0;
    }

    /** 文字列からの変換では、時点として正しく扱えないもの。 */
    private static boolean isDate(Class<?> type) {
        return java.util.Date.class.isAssignableFrom(type);
    }

    /** Java のオブジェクトを作る式。 */
    private static String expression(Scalar scalar) {
        Class<?> type = scalar.type();
        String text = quote(scalar.text());
        String javaType = "Java.type(" + quote(type.getName()) + ")";
        if (type.isEnum()) {
            return javaType + (IDENTIFIER.matcher(scalar.text()).matches() ? "." + scalar.text() : "[" + text + "]");
        }
        if (type == BigDecimal.class || type == BigInteger.class) {
            return "new (" + javaType + ")(" + text + ")";
        }
        if (type == byte[].class) {
            return "Java.type(\"java.util.Base64\").getDecoder().decode(" + text + ")";
        }
        if (isDate(type)) {
            if (!type.getName().equals("java.sql.Date") && !type.getName().equals("java.sql.Time")) {
                return javaType + ".from(" + expression(new Scalar(Instant.class, scalar.text())) + ")";
            }
            return MILLISECONDS.matcher(scalar.text()).matches() ? "new (" + javaType + ")(" + scalar.text() + ")"
                    : javaType + ".valueOf(" + text + ")";
        }
        String factory = FACTORIES.get(type);
        return factory == null ? text : javaType + "." + factory + "(" + text + ")";
    }

    /** 変数の値のメンバーを読む式。変数が null でもよい。 */
    static String member(String variable, String name) {
        return variable + "?." + (IDENTIFIER.matcher(name).matches() ? name : "[" + quote(name) + "]");
    }

    /** 変数の値が、そのクラスのオブジェクトかを調べる式。変数が null や、ほかの型の値でもよい。 */
    static String instance(String variable, Class<?> type) {
        String name = quote(type.getName());
        // 公開されていないクラスは、Java.type で得ようとすると例外になる。
        return Modifier.isPublic(type.getModifiers()) ? variable + " instanceof Java.type(" + name + ")"
                : variable + "?.getClass?.()?.getName() === " + name;
    }

    /**
     * 変数の値が、写した値({@link Scalar} か {@link Null})と同じかを調べる式。変数が null や、ほかの型の値でもよい。
     *
     * @param variable 変数か、{@link #member} で値を得る式
     */
    static String condition(String variable, ValueSnapshot value) {
        if (!(value instanceof Scalar scalar)) {
            return variable + " === null";
        }
        Class<?> type = scalar.type();
        String text = scalar.text();
        if (type == String.class || type == Character.class) {
            return variable + " === " + quote(text);
        }
        // === では、NaN が自身と等しくならず、0.0 と -0.0 が等しくなる。
        if (type == Double.class) {
            return "Object.is(" + variable + ", " + text + ")";
        }
        if (type == Float.class) {
            return "Object.is(" + variable + ", Math.fround(" + text + "))";
        }
        if (LITERALS.contains(type) || (type == Long.class && isSafeInteger(text))) {
            return variable + " === " + text;
        }
        if (type.isEnum()) {
            return variable + "?.name?.() === " + quote(text);
        }
        // これらの text は、toString() の結果と違う。
        if (isDate(type) || type == Locale.class) {
            return expression(scalar) + ".equals(" + variable + ")";
        }
        if (type == byte[].class) {
            return "Java.type(\"java.util.Objects\").deepEquals(" + variable + ", " + expression(scalar) + ")";
        }
        return "String(" + variable + ") === " + quote(text);
    }

    /** オブジェクトリテラルの項目名。{@code __proto__} は、そのまま書くと、項目ではなく原型の指定になる。 */
    private static String name(String name) {
        if (name.equals("__proto__")) {
            return "[" + quote(name) + "]";
        }
        return IDENTIFIER.matcher(name).matches() ? name : quote(name);
    }

    /** 文字列リテラル。改行や引用符のほか、表示を惑わせる、目に見えない文字も書き換える。 */
    static String quote(String value) {
        StringBuilder text = new StringBuilder("\"");
        value.codePoints().forEach(c -> {
            switch (c) {
                case '"', '\\' -> text.append('\\').append((char) c);
                case '\n' -> text.append("\\n");
                case '\r' -> text.append("\\r");
                case '\t' -> text.append("\\t");
                default -> {
                    if (isInvisible(c)) {
                        for (char unit : Character.toChars(c)) {
                            text.append("\\u%04x".formatted((int) unit));
                        }
                    } else {
                        text.appendCodePoint(c);
                    }
                }
            }
        });
        return text.append('"').toString();
    }

    static boolean isInvisible(int codePoint) {
        return switch (Character.getType(codePoint)) {
            case Character.CONTROL, Character.FORMAT, Character.LINE_SEPARATOR, Character.PARAGRAPH_SEPARATOR,
                    Character.SURROGATE, Character.PRIVATE_USE, Character.UNASSIGNED ->
                true;
            default -> false;
        };
    }
}
