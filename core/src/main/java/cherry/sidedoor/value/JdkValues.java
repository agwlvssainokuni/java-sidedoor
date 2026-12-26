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
import java.math.BigDecimal;
import java.math.BigInteger;
import java.net.InetAddress;
import java.net.URI;
import java.net.URL;
import java.nio.charset.Charset;
import java.nio.file.Path;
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
import java.time.temporal.TemporalAccessor;
import java.time.temporal.TemporalAmount;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.Collection;
import java.util.Collections;
import java.util.Currency;
import java.util.Date;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Hashtable;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.LinkedList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalDouble;
import java.util.OptionalInt;
import java.util.OptionalLong;
import java.util.PriorityQueue;
import java.util.Properties;
import java.util.Set;
import java.util.Stack;
import java.util.TimeZone;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.UUID;
import java.util.Vector;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentSkipListMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CopyOnWriteArraySet;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import org.jspecify.annotations.Nullable;

import cherry.sidedoor.value.ValueSnapshot.Scalar;

/**
 * JDK の標準のクラスの値を調べる。
 *
 * <p>アプリやフレームワークのクラスのメソッドは、標準のクラスを通して間接にも呼ばない。標準のクラスを継承したアプリのクラスは、
 * 標準のクラスとして扱わない。
 */
final class JdkValues {

    /** これより桁の多い数値は、文字列にするのに時間がかかるので、大きさだけを示す。 */
    private static final int MAX_BITS = 512;

    /**
     * 要素を自身で持つコレクションとマップ。{@code Collections.unmodifiableList} などの、ほかのコレクションを包むものは
     * 含めない。{@code size()} を呼ぶだけでも、包んだコレクション(遅延読込みのものなど)のメソッドが動くためである。
     */
    private static final Set<Class<?>> CONTAINERS = Set.of(ArrayList.class, LinkedList.class, ArrayDeque.class,
            PriorityQueue.class, Vector.class, Stack.class, CopyOnWriteArrayList.class, HashSet.class,
            LinkedHashSet.class, TreeSet.class, CopyOnWriteArraySet.class, HashMap.class, LinkedHashMap.class,
            TreeMap.class, EnumMap.class, IdentityHashMap.class, Hashtable.class, Properties.class,
            ConcurrentHashMap.class, ConcurrentSkipListMap.class);

    /** {@link #CONTAINERS} と同じく要素を自身で持つもののうち、クラスが公開されていないもの。 */
    private static final Set<Class<?>> HIDDEN_CONTAINERS = Stream.of(List.of(), List.of(1),
            List.of(1, 2, 3).subList(0, 1), Set.of(), Set.of(1), Map.of(), Map.of(1, 1), Arrays.asList(),
            Collections.emptyList(), Collections.emptySet(), Collections.emptyMap(), Collections.singletonList(1),
            Collections.singleton(1), Collections.singletonMap(1, 1), Collections.nCopies(1, 1),
            new ArrayList<>().subList(0, 0), new HashMap<>().keySet(), new HashMap<>().values(),
            new LinkedHashMap<>().keySet(), new LinkedHashMap<>().values(), ConcurrentHashMap.newKeySet())
            .<Class<?>>map(Object::getClass).collect(Collectors.toUnmodifiableSet());

    /** {@code JdbcTemplate} が返す行。JDK のクラスではないが、要素を自身で持つ。 */
    private static final String CASE_INSENSITIVE_MAP = "org.springframework.util.LinkedCaseInsensitiveMap";

    private static final Set<Class<?>> NUMBERS = Set.of(Byte.class, Short.class, Integer.class, Long.class,
            Float.class, Double.class, AtomicInteger.class, AtomicLong.class);

    private JdkValues() {
    }

    /** JDK のクラスか。 */
    static boolean isJdk(Class<?> type) {
        String module = type.getModule().getName();
        return module != null && (module.startsWith("java.") || module.startsWith("jdk."));
    }

    /** 中身を調べてよいコレクションか。 */
    static boolean isCollection(Object value) {
        return value instanceof Collection
                && (isContainer(value.getClass()) || (value instanceof EnumSet && isJdk(value.getClass())));
    }

    /** 中身を調べてよいマップか。 */
    static boolean isMap(Object value) {
        return value instanceof Map && (isContainer(value.getClass()) || isCaseInsensitive(value));
    }

    /** キーの大文字と小文字を区別しないマップか。 */
    static boolean isCaseInsensitive(Object value) {
        return value.getClass().getName().equals(CASE_INSENSITIVE_MAP);
    }

    private static boolean isContainer(Class<?> type) {
        return CONTAINERS.contains(type) || HIDDEN_CONTAINERS.contains(type);
    }

    /** null・空・0・false のいずれかであること。調べられない値は、そうでないものとする。 */
    static boolean isAbsent(@Nullable Object value) {
        return switch (value) {
            case null -> true;
            case String string -> string.isEmpty();
            case StringBuilder builder -> builder.isEmpty();
            case Boolean bool -> !bool;
            case AtomicBoolean bool -> bool.getClass() == AtomicBoolean.class && !bool.get();
            case BigDecimal number -> number.getClass() == BigDecimal.class && number.signum() == 0;
            case BigInteger number -> number.getClass() == BigInteger.class && number.signum() == 0;
            case Number number -> NUMBERS.contains(number.getClass()) && number.doubleValue() == 0;
            case Optional<?> optional -> optional.isEmpty();
            case OptionalInt optional -> optional.isEmpty();
            case OptionalLong optional -> optional.isEmpty();
            case OptionalDouble optional -> optional.isEmpty();
            case Collection<?> collection -> isCollection(collection) && collection.isEmpty();
            case Map<?, ?> map -> isMap(map) && map.isEmpty();
            default -> value.getClass().isArray() && Array.getLength(value) == 0;
        };
    }

    /**
     * 文字列以外の、1つの値を表すもの(数値や日時など)を、文字列にする。
     *
     * @return 当てはまらなければ null
     */
    static @Nullable String text(Object value) {
        // 列挙型の name() は final なので、アプリの列挙型でもアプリのコードは動かない。
        if (value instanceof Enum<?> constant) {
            return constant.name();
        }
        if (!isJdk(value.getClass())) {
            return null;
        }
        return switch (value) {
            case BigDecimal number -> isLarge(number.unscaledValue()) ? large("BigDecimal", number.unscaledValue())
                    : number.toString();
            case BigInteger number -> isLarge(number) ? large("BigInteger", number) : number.toString();
            case Number number when NUMBERS.contains(number.getClass()) -> number.toString();
            case Boolean _, AtomicBoolean _, TemporalAccessor _, TemporalAmount _, ZoneId _, UUID _, Locale _,
                    Currency _, URI _, URL _, InetAddress _, Path _, Charset _, Pattern _, OptionalInt _,
                    OptionalLong _, OptionalDouble _ -> value.toString();
            case Date date -> text(date);
            case TimeZone zone -> zone.getID();
            case Class<?> type -> TypeNames.of(type) + ".class";
            default -> null;
        };
    }

    /** 日時は、読むだけで内部の状態を変えることがあるので、写しを使う。 */
    @SuppressWarnings("JavaUtilDate") // 対象アプリが使う値を表示するため。
    private static String text(Date date) {
        Date copy = (Date) date.clone();
        // java.sql の日付・時刻・日時の文字列は、それぞれの型に合う形になっている。
        return copy.getClass() == Date.class
                ? OffsetDateTime.ofInstant(copy.toInstant(), ZoneId.systemDefault()).toString() : copy.toString();
    }

    /**
     * 1つの値を表すもののうち、文字列から同じ値を組み立て直せるもの。{@link #text} と違い、文字列も含む。
     *
     * @return 当てはまらなければ null
     */
    static @Nullable Scalar scalar(Object value) {
        if (value instanceof Enum<?> constant) {
            return new Scalar(constant.getDeclaringClass(), constant.name());
        }
        if (!isJdk(value.getClass())) {
            return null;
        }
        // 実装のクラスは公開されていない。
        if (value instanceof ZoneId zone) {
            return new Scalar(ZoneId.class, zone.getId());
        }
        String text = switch (value) {
            case String _, Character _, Boolean _, Byte _, Short _, Integer _, Long _, Float _, Double _, UUID _,
                    URI _, LocalDate _, LocalTime _, LocalDateTime _, OffsetDateTime _, OffsetTime _,
                    ZonedDateTime _, Instant _, Year _, YearMonth _, MonthDay _, Duration _, Period _ ->
                value.toString();
            case BigDecimal number when !isLarge(number.unscaledValue()) -> number.toString();
            case BigInteger number when !isLarge(number) -> number.toString();
            case Currency currency -> currency.getCurrencyCode();
            case Locale locale when Locale.forLanguageTag(locale.toLanguageTag()).equals(locale) ->
                locale.toLanguageTag();
            case Date date -> dateText(date);
            case byte[] bytes -> Base64.getEncoder().encodeToString(bytes);
            default -> null;
        };
        return text == null ? null : new Scalar(value.getClass(), text);
    }

    /**
     * 1つの値を表すもののうち、{@link #scalar} では表せないものの、値を正確に表す文字列。
     *
     * @return 当てはまらなければ null
     */
    static @Nullable String exactText(Object value) {
        return switch (value) {
            case StringBuilder builder -> builder.toString();
            // 桁が多いので、文字列にしない。
            case BigDecimal _, BigInteger _ -> null;
            default -> text(value);
        };
    }

    /** {@code java.sql} の日付と時刻は、時点に変換できない。日付に時刻が付いているときなどは、ミリ秒で表す。 */
    @SuppressWarnings("JavaUtilDate") // 対象アプリが使う値を写すため。
    private static String dateText(Date date) {
        Date copy = (Date) date.clone();
        Date shown = switch (copy.getClass().getName()) {
            case "java.sql.Date" -> java.sql.Date.valueOf(copy.toString());
            case "java.sql.Time" -> java.sql.Time.valueOf(copy.toString());
            default -> null;
        };
        if (shown == null) {
            return copy.toInstant().toString();
        }
        return shown.getTime() == copy.getTime() ? copy.toString() : Long.toString(copy.getTime());
    }

    private static boolean isLarge(BigInteger number) {
        return number.bitLength() > MAX_BITS;
    }

    private static String large(String type, BigInteger number) {
        return "%s(%dビット)".formatted(type, number.bitLength());
    }
}
