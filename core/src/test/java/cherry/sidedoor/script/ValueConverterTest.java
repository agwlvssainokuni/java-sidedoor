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
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Stream;

import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.core.MethodParameter;
import org.springframework.util.ReflectionUtils;

@Timeout(value = 30, threadMode = Timeout.ThreadMode.SEPARATE_THREAD)
class ValueConverterTest {

    record Dto(@Nullable Long val, @Nullable String name) {
    }

    record Nested(Dto dto, List<Dto> list, LocalDate date, DayOfWeek day, BigDecimal amount) {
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

        abstract Optional<Dto> optionalDto();

        abstract Iterable<Dto> iterableDto();

        abstract <T extends Comparable<T>> List<T> comparableList();

        abstract CharSequence charSequence();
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

    @Test
    void nullはプリミティブ型以外ならnullになる() {
        assertThat(convert(null, "integer")).isNull();
        assertThat(convert(null, "optionalDto")).isNull();
    }

    @Test
    void 変換先の型のインスタンスはそのまま渡す() {
        Dto dto = new Dto(1L, "a");
        assertThat(convert(dto, "dto")).isSameAs(dto);
        List<Dto> list = new ArrayList<>(List.of(dto));
        assertThat(convert(list, "dtoList")).isSameAs(list);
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
