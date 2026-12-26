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

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalDouble;
import java.util.OptionalInt;
import java.util.OptionalLong;
import java.util.Set;
import java.util.TimeZone;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.Future;
import java.util.concurrent.FutureTask;
import java.util.stream.Stream;

import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.core.MethodParameter;
import org.springframework.util.ReflectionUtils;

import com.fasterxml.jackson.annotation.JsonFormat;
import com.fasterxml.jackson.annotation.JsonIdentityInfo;
import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.ObjectIdGenerators;

@Timeout(value = 30, threadMode = Timeout.ThreadMode.SEPARATE_THREAD)
class ValueConverterTest {

    record Dto(@Nullable Long val, @Nullable String name) {
    }

    record Nested(Dto dto, List<Dto> list, LocalDate date, DayOfWeek day, BigDecimal amount) {
    }

    @SuppressWarnings("ArrayRecordComponent") // 配列の項目への変換を試すため
    record Scalars(@Nullable Byte by, byte @Nullable [] bytes, @Nullable Float fl, double @Nullable [] doubles,
            @Nullable Boolean flag, @Nullable Integer number, @Nullable Long millis, @Nullable LocalDate date,
            @Nullable LocalDateTime dateTime, @Nullable LocalTime time, @Nullable OffsetDateTime offset,
            @Nullable String string, @Nullable Object object, @Nullable Character character, @Nullable DayOfWeek day,
            @Nullable List<LocalDate> dates, @JsonFormat(pattern = "yyyy/MM/dd") @Nullable LocalDate formatted) {
    }

    record OptionalHolder(Optional<String> text, OptionalInt number) {
    }

    record Properties(Map<String, Object> properties) {
    }

    interface Repository<T> {
        <S extends T> S save(S entity);

        <S extends T> List<S> saveAll(Iterable<S> entities);

        List<T> findAll();

        T[] array();
    }

    interface DtoRepository extends Repository<Dto> {
    }

    @SuppressWarnings("unused")
    abstract static class Targets {
        abstract int primitiveInt();

        abstract long primitiveLong();

        abstract Integer integer();

        abstract Long wrappedLong();

        abstract Double wrappedDouble();

        abstract BigDecimal decimal();

        abstract String string();

        abstract Object object();

        abstract LocalDate localDate();

        abstract LocalTime localTime();

        abstract LocalDateTime localDateTime();

        abstract Instant instant();

        abstract DayOfWeek dayOfWeek();

        abstract Dto dto();

        abstract Nested nested();

        abstract Dto[] dtoArray();

        abstract long[] longArray();

        abstract Set<Long> longSet();

        abstract List<Long> longList();

        abstract List<Dto> dtoList();

        abstract List<List<Dto>> dtoListList();

        abstract Map<String, Dto> dtoMap();

        abstract Map<String, List<Long>> longListMap();

        abstract Map<Integer, String> integerKeyMap();

        abstract Map<String, Object> stringKeyMap();

        abstract Properties properties();

        abstract Order order();

        abstract IdentifiedHolder identifiedHolder();

        abstract Optional<Dto> optionalDto();

        abstract Iterable<Dto> iterableDto();

        abstract <T extends Comparable<T>> List<T> comparableList();

        abstract CharSequence charSequence();

        abstract byte primitiveByte();

        abstract byte[] byteArray();

        abstract boolean[] booleanArray();

        abstract char character();

        abstract char[] charArray();

        abstract float primitiveFloat();

        abstract Float wrappedFloat();

        abstract double primitiveDouble();

        abstract boolean primitiveBoolean();

        abstract Boolean wrappedBoolean();

        abstract OffsetDateTime offsetDateTime();

        abstract java.util.Date utilDate();

        abstract List<LocalDate> localDateList();

        abstract Optional<String> optionalString();

        abstract Optional<Integer> optionalInteger();

        abstract OptionalInt optionalInt();

        abstract OptionalLong optionalLong();

        abstract OptionalDouble optionalDouble();

        abstract List<Optional<String>> optionalStringList();

        abstract Map<String, Optional<String>> optionalStringMap();

        abstract List<OptionalInt> optionalIntList();

        abstract OptionalLong[] optionalLongArray();

        abstract Map<String, OptionalDouble> optionalDoubleMap();

        abstract OptionalHolder optionalHolder();

        abstract List<String> stringList();

        abstract List<Float> floatList();

        abstract Scalars scalars();

        abstract CompletableFuture<Dto> completableDto();

        abstract CompletionStage<List<Long>> longListStage();

        abstract Future<Optional<Long>> optionalFuture();

        abstract CompletableFuture<Void> completableVoid();

        abstract CompletableFuture<?> completableAny();

        @SuppressWarnings("rawtypes")
        abstract Future rawFuture();

        abstract CustomFuture<Long> customFuture();
    }

    static class CustomFuture<T> extends CompletableFuture<T> {
    }

    interface AsyncRepository<T> {

        <S extends T> CompletableFuture<List<S>> findAsync();
    }

    interface AsyncDtoRepository extends AsyncRepository<Dto> {
    }

    private final ValueConverter converter = new ValueConverter(getClass().getClassLoader());

    private @Nullable Object convert(@Nullable Object value, String target) {
        return converter.convert(value, new MethodParameter(ReflectionUtils.findMethod(Targets.class, target), -1));
    }

    private static MethodParameter parameter(Class<?> type, String method, int index) {
        return new MethodParameter(Stream.of(type.getMethods()).filter(m -> m.getName().equals(method)).findFirst()
                .orElseThrow(), index).withContainingClass(type);
    }

    static Stream<Arguments> conversions() {
        Dto dto1 = new Dto(1L, null);
        return Stream.of(
                Arguments.of(1, "primitiveLong", 1L),
                Arguments.of(1L, "primitiveInt", 1),
                Arguments.of(1, "wrappedLong", 1L),
                Arguments.of(1, "wrappedDouble", 1.0),
                Arguments.of(1, "decimal", BigDecimal.ONE),
                Arguments.of(1.1, "decimal", new BigDecimal("1.1")),
                Arguments.of(BigInteger.TWO.pow(70), "decimal", new BigDecimal(BigInteger.TWO.pow(70))),
                Arguments.of("1.10", "decimal", new BigDecimal("1.10")),
                Arguments.of("12", "integer", 12),
                Arguments.of(1.0, "integer", 1),
                Arguments.of(new BigDecimal("1E+3"), "primitiveLong", 1000L),
                Arguments.of(12, "string", "12"),
                Arguments.of("x", "charSequence", "x"),
                Arguments.of("2026-01-02", "localDate", LocalDate.of(2026, 1, 2)),
                Arguments.of("03:04:05", "localTime", LocalTime.of(3, 4, 5)),
                Arguments.of("2026-01-02T03:04:05", "localDateTime", LocalDateTime.of(2026, 1, 2, 3, 4, 5)),
                Arguments.of("1970-01-01T00:00:00Z", "instant", Instant.EPOCH),
                Arguments.of("MONDAY", "dayOfWeek", DayOfWeek.MONDAY),
                Arguments.of(Map.of("val", 1), "dto", dto1),
                Arguments.of(Map.of("val", 1), "object", Map.of("val", 1)),
                Arguments.of(List.of(1, 2), "object", List.of(1, 2)),
                Arguments.of(List.of(1, 2), "longSet", Set.of(1L, 2L)),
                Arguments.of(List.of(1, "2"), "longList", List.of(1L, 2L)),
                Arguments.of(new int[] { 1, 2 }, "longList", List.of(1L, 2L)),
                Arguments.of(List.of(1, 2), "longArray", new long[] { 1, 2 }),
                Arguments.of(List.of(Map.of("val", 1)), "dtoArray", new Dto[] { dto1 }),
                Arguments.of(List.of(Map.of("val", 1), new Dto(2L, "b")), "dtoList", List.of(dto1, new Dto(2L, "b"))),
                Arguments.of(List.of(List.of(Map.of("val", 1))), "dtoListList", List.of(List.of(dto1))),
                Arguments.of(Map.of("a", Map.of("val", 1)), "dtoMap", Map.of("a", dto1)),
                Arguments.of(Map.of("a", List.of(1)), "longListMap", Map.of("a", List.of(1L))),
                Arguments.of(Map.of("1", 2), "integerKeyMap", Map.of(1, "2")),
                Arguments.of(Map.of("val", 1), "optionalDto", Optional.of(dto1)),
                Arguments.of(List.of(Map.of("val", 1)), "iterableDto", List.of(dto1)),
                Arguments.of(List.of(dto1), "iterableDto", List.of(dto1)),
                Arguments.of(List.of(1), "comparableList", List.of(1)),
                Arguments.of(Map.of("dto", Map.of("val", 1), "list", List.of(Map.of("name", "x")), "date", "2026-01-02",
                        "day", "SUNDAY", "amount", new BigDecimal("1.10")), "nested",
                        new Nested(dto1, List.of(new Dto(null, "x")), LocalDate.of(2026, 1, 2), DayOfWeek.SUNDAY,
                                new BigDecimal("1.10"))));
    }

    @ParameterizedTest
    @MethodSource("conversions")
    void 宣言の型へ変換する(Object value, String target, Object expected) {
        assertThat(convert(value, target)).isEqualTo(expected);
    }

    static Stream<Arguments> failures() {
        return Stream.of(
                Arguments.of(null, "primitiveInt"),
                Arguments.of("", "primitiveInt"),
                Arguments.of(2147483648L, "integer"),
                Arguments.of(BigInteger.TWO.pow(63), "primitiveLong"),
                Arguments.of("abc", "integer"),
                Arguments.of(1.5, "primitiveInt"),
                Arguments.of(new BigDecimal("1.5"), "wrappedLong"),
                Arguments.of(Double.NaN, "integer"),
                Arguments.of(Double.POSITIVE_INFINITY, "integer"),
                Arguments.of(List.of(1.5), "longList"),
                Arguments.of(Map.of("val", 1.5), "dto"),
                Arguments.of(List.of(1, 2), "integer"),
                Arguments.of(List.of(1), "integer"),
                Arguments.of(List.of(), "integer"),
                Arguments.of(new int[] { 1 }, "integer"),
                Arguments.of(List.of("a", "b"), "string"),
                Arguments.of("2026-13-01", "localDate"),
                Arguments.of("FUNDAY", "dayOfWeek"),
                Arguments.of(Map.of("val", "x"), "dto"),
                Arguments.of(Map.of("vall", 1), "dto"),
                Arguments.of(Map.of("val", 1), "string"),
                Arguments.of(List.of(Map.of("val", "x")), "dtoList"));
    }

    @ParameterizedTest
    @MethodSource("failures")
    void 変換できなければエラーになる(@Nullable Object value, String target) {
        assertThatExceptionOfType(ValueConversionException.class).isThrownBy(() -> convert(value, target));
    }

    static Stream<Arguments> futures() {
        return Stream.of(
                Arguments.of(Map.of("val", 1), "completableDto", new Dto(1L, null)),
                Arguments.of(null, "completableDto", null),
                Arguments.of(List.of(1, "2"), "longListStage", List.of(1L, 2L)),
                Arguments.of(null, "longListStage", null),
                Arguments.of(1, "optionalFuture", Optional.of(1L)),
                Arguments.of(null, "optionalFuture", Optional.empty()),
                Arguments.of(null, "completableVoid", null),
                Arguments.of("捨てる値", "completableVoid", null),
                Arguments.of(Map.of("a", 1), "completableVoid", null),
                Arguments.of(Map.of("a", 1), "completableAny", Map.of("a", 1)),
                Arguments.of("x", "rawFuture", "x"));
    }

    /** 正常に終わっている結果の値。終わっていなければ失敗する。 */
    private static @Nullable Object completed(@Nullable Object future) {
        assertThat(future).isInstanceOf(CompletableFuture.class);
        return ((CompletableFuture<?>) future).resultNow();
    }

    @ParameterizedTest
    @MethodSource("futures")
    void 非同期の結果は中身を変換して終わったものにする(@Nullable Object value, String target, @Nullable Object expected) {
        assertThat(completed(convert(value, target))).isEqualTo(expected);
    }

    @Test
    void 非同期の結果の型変数を解決して変換する() {
        Object converted = converter.convert(List.of(Map.of("val", 1)),
                parameter(AsyncDtoRepository.class, "findAsync", -1));
        assertThat(completed(converted)).isEqualTo(List.of(new Dto(1L, null)));
    }

    @Test
    void 非同期の結果の型のインスタンスはそのまま渡す() {
        CompletableFuture<Object> running = new CompletableFuture<>();
        for (String target : List.of("completableDto", "longListStage", "optionalFuture", "completableVoid")) {
            assertThat(convert(running, target)).isSameAs(running);
        }
        FutureTask<Object> task = new FutureTask<>(() -> "x");
        assertThat(convert(task, "rawFuture")).isSameAs(task);
    }

    /** 作り方が分からないので、対象アプリが作った型には包まない。 */
    @Test
    void 非同期の結果の中身を変換できないときと独自の型はエラーになる() {
        assertThatExceptionOfType(ValueConversionException.class)
                .isThrownBy(() -> convert(Map.of("vall", 1), "completableDto")).withMessageContaining("vall");
        assertThatExceptionOfType(ValueConversionException.class).isThrownBy(() -> convert(1, "customFuture"));
        assertThat(convert(null, "customFuture")).isNull();
    }

    private static final Instant LOCAL_MIDNIGHT = Instant.parse("2026-01-01T15:00:00Z");

    private static final LocalDate DATE = LocalDate.of(2026, 1, 2);

    private TimeZone defaultTimeZone;

    /** 日付がずれたときに気付けるよう、UTC でないタイムゾーンにする。 */
    @BeforeEach
    void setTimeZone() {
        defaultTimeZone = TimeZone.getDefault();
        TimeZone.setDefault(TimeZone.getTimeZone("Asia/Tokyo"));
    }

    @AfterEach
    void restoreTimeZone() {
        TimeZone.setDefault(defaultTimeZone);
    }

    static Stream<Arguments> dates() {
        return Stream.of(
                Arguments.of("localDate", DATE),
                Arguments.of("localDateTime", DATE.atStartOfDay()),
                Arguments.of("localTime", LocalTime.MIDNIGHT),
                Arguments.of("instant", LOCAL_MIDNIGHT),
                Arguments.of("utilDate", java.util.Date.from(LOCAL_MIDNIGHT)));
    }

    @ParameterizedTest
    @MethodSource("dates")
    void JavaScriptのDateは既定のタイムゾーンで変換する(String target, Object expected) {
        assertThat(convert(LOCAL_MIDNIGHT, target)).isEqualTo(expected);
    }

    @Test
    void コレクションや項目の中のDateも同じように変換する() {
        assertThat(convert(List.of(LOCAL_MIDNIGHT), "localDateList")).isEqualTo(List.of(DATE));
        assertThat(((OffsetDateTime) convert(LOCAL_MIDNIGHT, "offsetDateTime")).toInstant()).isEqualTo(LOCAL_MIDNIGHT);
        Scalars scalars = scalars(Map.of("date", LOCAL_MIDNIGHT, "dateTime", LOCAL_MIDNIGHT, "time", LOCAL_MIDNIGHT,
                "offset", LOCAL_MIDNIGHT, "millis", LOCAL_MIDNIGHT, "object", LOCAL_MIDNIGHT, "string", LOCAL_MIDNIGHT,
                "dates", List.of(LOCAL_MIDNIGHT)));
        assertThat(scalars.date()).isEqualTo(DATE);
        assertThat(scalars.dateTime()).isEqualTo(DATE.atStartOfDay());
        assertThat(scalars.time()).isEqualTo(LocalTime.MIDNIGHT);
        assertThat(scalars.offset().toInstant()).isEqualTo(LOCAL_MIDNIGHT);
        assertThat(scalars.millis()).isEqualTo(LOCAL_MIDNIGHT.toEpochMilli());
        assertThat(scalars.object()).isEqualTo(LOCAL_MIDNIGHT);
        assertThat(scalars.string()).isEqualTo("2026-01-01T15:00:00Z");
        assertThat(scalars.dates()).containsExactly(DATE);
    }

    private Scalars scalars(Map<String, Object> value) {
        return (Scalars) convert(value, "scalars");
    }

    @Test
    void 項目も宣言の型へ変換する() {
        Scalars scalars = scalars(Map.of("by", 127, "bytes", List.of(1, -128), "fl", 1.5, "doubles",
                List.of(1, new BigDecimal("2.5")), "flag", "true", "number", "12", "formatted", "2026/01/02", "date",
                "2026-01-02", "dateTime", "2026-01-02T03:04:05"));
        assertThat(scalars.by()).isEqualTo((byte) 127);
        assertThat(scalars.bytes()).containsExactly(1, -128);
        assertThat(scalars.fl()).isEqualTo(1.5f);
        assertThat(scalars.doubles()).containsExactly(1, 2.5);
        assertThat(scalars.flag()).isTrue();
        assertThat(scalars.number()).isEqualTo(12);
        assertThat(scalars.formatted()).isEqualTo(DATE);
        assertThat(scalars.date()).isEqualTo(DATE);
        assertThat(scalars.dateTime()).isEqualTo(LocalDateTime.of(2026, 1, 2, 3, 4, 5));
        assertThat(scalars(Map.of("string", "", "object", "")).string()).isEmpty();
        assertThat(scalars(Map.of("string", "", "object", "")).object()).isEqualTo("");
        assertThat(scalars(Map.of("bytes", "AQI=")).bytes()).containsExactly(1, 2);
    }

    static Stream<Arguments> lossyScalars() {
        return Stream.of(
                Arguments.of(200, "primitiveByte", "by"),
                Arguments.of(-129, "primitiveByte", "by"),
                Arguments.of(List.of(200), "byteArray", "bytes"),
                Arguments.of(new BigDecimal("1e300").toBigInteger(), "primitiveFloat", "fl"),
                Arguments.of(1e300, "wrappedFloat", "fl"),
                Arguments.of("1e300", "wrappedFloat", "fl"),
                Arguments.of(List.of(new BigDecimal("1e400")), "floatList", "doubles"),
                Arguments.of(new BigDecimal("1e400"), "primitiveDouble", "doubles"),
                Arguments.of(5, "primitiveBoolean", "flag"),
                Arguments.of(1, "wrappedBoolean", "flag"),
                Arguments.of(List.of(5, 0), "booleanArray", "flag"),
                Arguments.of("", "integer", "number"),
                Arguments.of(" ", "integer", "number"),
                Arguments.of("1 2", "integer", "number"),
                Arguments.of("", "wrappedBoolean", "flag"),
                Arguments.of("", "localDate", "date"),
                Arguments.of("", "offsetDateTime", "offset"),
                Arguments.of("", "dayOfWeek", "day"),
                Arguments.of("", "character", "character"),
                Arguments.of("", "byteArray", "bytes"),
                Arguments.of("", "stringList", "dates"),
                Arguments.of(List.of(""), "longList", "dates"),
                Arguments.of("", "dto", "offset"),
                Arguments.of("", "optionalInteger", "number"),
                Arguments.of("2026-01-01T15:00:00Z", "localDate", "date"),
                Arguments.of("2026-01-02T03:04:05", "localDate", "date"),
                Arguments.of("2026-01-02T00:00:00+09:00", "localDate", "date"),
                Arguments.of("2026-01-01T15:00:00Z", "localDateTime", "dateTime"),
                Arguments.of("2026-01-02T00:00:00+09:00", "localDateTime", "dateTime"),
                Arguments.of("2026-01-02T03:04:05", "localTime", "time"),
                Arguments.of("03:04:05Z", "localTime", "time"),
                Arguments.of(java.util.Date.from(LOCAL_MIDNIGHT), "localDate", "date"),
                Arguments.of(5, "localDate", "date"));
    }

    @ParameterizedTest
    @MethodSource("lossyScalars")
    void 値が黙って変わる変換は入れ子でもエラーになる(Object value, String target, String component) {
        assertThatExceptionOfType(ValueConversionException.class).as("最上位").isThrownBy(() -> convert(value, target));
        assertThatExceptionOfType(ValueConversionException.class).as("項目")
                .isThrownBy(() -> scalars(Map.of(component, value)));
    }

    @Test
    void 空文字は文字列として受け取れる型へは変換できる() {
        assertThat(convert("", "string")).isEqualTo("");
        assertThat(convert("", "charSequence")).isEqualTo("");
        assertThat(convert("", "object")).isEqualTo("");
        assertThat(convert("", "optionalString")).isEqualTo(Optional.of(""));
        assertThat(convert("", "charArray")).isEqualTo(new char[0]);
        assertThat(convert("a, b", "charArray")).isEqualTo("a, b".toCharArray());
        assertThat(convert(List.of(""), "stringList")).isEqualTo(List.of(""));
        assertThat(convert(" ", "character")).isEqualTo(' ');
    }

    @Test
    void 無限大は無限大のまま渡せる() {
        assertThat(convert(Double.POSITIVE_INFINITY, "primitiveFloat")).isEqualTo(Float.POSITIVE_INFINITY);
        assertThat(convert("-Infinity", "primitiveDouble")).isEqualTo(Double.NEGATIVE_INFINITY);
    }

    @Test
    void nullはプリミティブ型以外ならnullになる() {
        assertThat(convert(null, "integer")).isNull();
        assertThat(convert(null, "object")).isNull();
        assertThat(convert(null, "dtoList")).isNull();
        assertThatExceptionOfType(ValueConversionException.class).isThrownBy(() -> convert(null, "primitiveBoolean"));
    }

    @Test
    void nullはOptional系の型なら空の値になる() {
        assertThat(convert(null, "optionalDto")).isEqualTo(Optional.empty());
        assertThat(convert(null, "optionalString")).isEqualTo(Optional.empty());
        assertThat(convert(null, "optionalInt")).isEqualTo(OptionalInt.empty());
        assertThat(convert(null, "optionalLong")).isEqualTo(OptionalLong.empty());
        assertThat(convert(null, "optionalDouble")).isEqualTo(OptionalDouble.empty());
    }

    @Test
    void 要素や項目に入れたnullもOptional系の型なら空の値になる() {
        List<@Nullable String> elements = new ArrayList<>();
        elements.add("a");
        elements.add(null);
        assertThat(convert(elements, "optionalStringList")).isEqualTo(List.of(Optional.of("a"), Optional.empty()));
        Map<String, @Nullable Object> values = new HashMap<>();
        values.put("text", null);
        values.put("number", null);
        assertThat(convert(values, "optionalHolder"))
                .isEqualTo(new OptionalHolder(Optional.empty(), OptionalInt.empty()));
        assertThat(convert(Map.of("text", "a", "number", 1), "optionalHolder"))
                .isEqualTo(new OptionalHolder(Optional.of("a"), OptionalInt.of(1)));
        Map<String, @Nullable Object> map = new HashMap<>();
        map.put("k", null);
        assertThat(convert(map, "optionalStringMap")).isEqualTo(Map.of("k", Optional.empty()));
        assertThat(convert(map, "optionalDoubleMap")).isEqualTo(Map.of("k", OptionalDouble.empty()));
        assertThat(convert(Collections.singletonList(null), "optionalIntList")).isEqualTo(List.of(OptionalInt.empty()));
        assertThat(convert(Arrays.asList(1, null), "optionalIntList"))
                .isEqualTo(List.of(OptionalInt.of(1), OptionalInt.empty()));
        assertThat(convert(Collections.singletonList(null), "optionalLongArray"))
                .isEqualTo(new OptionalLong[] { OptionalLong.empty() });
    }

    @Test
    void 変換先の型のインスタンスはそのまま渡す() {
        Dto dto = new Dto(1L, "a");
        assertThat(convert(dto, "dto")).isSameAs(dto);
        List<Dto> list = new ArrayList<>(List.of(dto));
        assertThat(convert(list, "dtoList")).isSameAs(list);
    }

    interface Party {
    }

    /** JPA のエンティティのように、直列化すると失敗し、また、直列化では写せない項目を持つクラス。 */
    static class Member implements Party {

        @JsonIgnore
        public final String secret = "s";

        public Object getLazy() {
            throw new IllegalStateException("lazy");
        }
    }

    record Order(@Nullable Member member, @Nullable Party party, @Nullable Object object, List<Party> parties) {
    }

    @Test
    void 項目に入れた変換先の型のインスタンスはそのまま渡す() {
        Member member = new Member();
        Order order = (Order) convert(
                Map.of("member", member, "party", member, "object", member, "parties", List.of(member)), "order");
        assertThat(order.member()).isSameAs(member);
        assertThat(order.party()).isSameAs(member);
        assertThat(order.object()).isSameAs(member);
        assertThat(order.parties()).containsExactly(member);
    }

    /** 双方向の関連を JSON にするための、よくある書き方。 */
    @JsonIdentityInfo(generator = ObjectIdGenerators.PropertyGenerator.class, property = "id")
    static class Identified {

        public long id = 1;

        public List<Identified> links = List.of(this);
    }

    record IdentifiedHolder(Identified one, List<Identified> list) {
    }

    @Test
    void 識別子で参照を表すクラスのインスタンスもそのまま渡す() {
        Identified identified = new Identified();
        IdentifiedHolder holder = (IdentifiedHolder) convert(
                Map.of("one", identified, "list", List.of(identified)), "identifiedHolder");
        assertThat(holder.one()).isSameAs(identified);
        assertThat(holder.list()).containsExactly(identified);
        IdentifiedHolder created = (IdentifiedHolder) convert(
                Map.of("one", Map.of("id", 2, "links", List.of()), "list", List.of(2)), "identifiedHolder");
        assertThat(created.one().id).isEqualTo(2);
        assertThat(created.list()).containsExactly(created.one());
    }

    /** 変換先の型のインスタンスでなければ、項目の名前を合わせて作り直す。 */
    @Test
    void 項目に入れた別の型のオブジェクトは変換先の型へ変換する() {
        record Source(int val, String name) {
        }
        Source source = new Source(1, "a");
        Dto dto = new Dto(1L, "a");
        assertThat(convert(source, "dto")).isEqualTo(dto);
        assertThat(convert(List.of(source), "dtoList")).isEqualTo(List.of(dto));
        assertThat(convert(source, "stringKeyMap")).isEqualTo(Map.of("val", 1, "name", "a"));
        assertThat(convert(Map.of("dto", source, "list", List.of(source, dto)), "nested"))
                .isEqualTo(new Nested(dto, List.of(dto, dto), null, null, null));
        assertThat(convert(Map.of("properties", source), "properties"))
                .isEqualTo(new Properties(Map.of("val", 1, "name", "a")));
        // 文字列や数値の項目に、toString などで黙って変わった値が入らないようにする。
        assertThatExceptionOfType(ValueConversionException.class)
                .isThrownBy(() -> convert(Map.of("name", source), "dto"));
        assertThatExceptionOfType(ValueConversionException.class)
                .isThrownBy(() -> convert(Map.of("val", source), "dto"));
    }

    @Test
    void 変換できないときのメッセージに解決した型の名前を含める() {
        assertThatExceptionOfType(ValueConversionException.class)
                .isThrownBy(() -> converter.convert(Map.of("vall", 1), parameter(DtoRepository.class, "save", 0)))
                .withMessageContaining("を " + Dto.class.getName() + " に変換できません");
        assertThatExceptionOfType(ValueConversionException.class)
                .isThrownBy(() -> converter.convert(List.of(Map.of("vall", 1)),
                        parameter(DtoRepository.class, "saveAll", 0)))
                .withMessageContaining("を java.lang.Iterable<" + Dto.class.getName() + "> に変換できません");
    }

    @Test
    void 指定したクラスで型変数を解決する() {
        Dto dto = new Dto(1L, null);
        assertThat(converter.convert(Map.of("val", 1), parameter(DtoRepository.class, "save", 0))).isEqualTo(dto);
        assertThat(converter.convert(List.of(Map.of("val", 1)), parameter(DtoRepository.class, "saveAll", 0)))
                .isEqualTo(List.of(dto));
        assertThat(converter.convert(List.of(Map.of("val", 1)), parameter(DtoRepository.class, "findAll", -1)))
                .isEqualTo(List.of(dto));
        assertThat(converter.convert(List.of(Map.of("val", 1)), parameter(DtoRepository.class, "array", -1)))
                .isEqualTo(new Dto[] { dto });
    }

    @Test
    void 循環参照のあるJavaのオブジェクトの変換はエラーになる() {
        Map<String, Object> map = new HashMap<>();
        map.put("dto", map);
        assertThatExceptionOfType(ValueConversionException.class).isThrownBy(() -> convert(map, "nested"));
    }
}
