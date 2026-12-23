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

import java.math.BigDecimal;
import java.math.BigInteger;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.Collection;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalDouble;
import java.util.OptionalInt;
import java.util.OptionalLong;
import java.util.Set;

import org.jspecify.annotations.Nullable;
import org.springframework.boot.convert.ApplicationConversionService;
import org.springframework.core.convert.TypeDescriptor;
import org.springframework.core.convert.converter.Converter;
import org.springframework.core.convert.converter.ConverterFactory;
import org.springframework.util.NumberUtils;

/** 書き間違いに気付けるよう、値が黙って変わる変換をエラーにする変換サービス。コレクションの要素にも同じ規則が効く。 */
final class StrictConversionService extends ApplicationConversionService {

    /** null の代わりにする空の値。標準の変換では、{@code Optional} だけが空になる。 */
    private static final Map<Class<?>, Object> EMPTY_OPTIONALS = Map.of(Optional.class, Optional.empty(),
            OptionalInt.class, OptionalInt.empty(), OptionalLong.class, OptionalLong.empty(), OptionalDouble.class,
            OptionalDouble.empty());

    StrictConversionService() {
        // 並びの先頭だけを取り出す変換と、文字列へつなげる変換。
        for (Class<?> source : new Class<?>[] {Collection.class, Object[].class}) {
            removeConvertible(source, Object.class);
            removeConvertible(source, String.class);
        }
        addConverterFactory(new ExactNumberConverterFactory());
        // 標準の変換は、カンマで区切った並びとして扱う。
        addConverter(String.class, char[].class, String::toCharArray);
        // JavaScript の Date は Instant になる。スクリプトで書いたとおりの日時になるよう、既定のタイムゾーンで変換する。
        addConverter(Instant.class, LocalDateTime.class, StrictConversionService::toLocalDateTime);
        addConverter(Instant.class, LocalDate.class, instant -> toLocalDateTime(instant).toLocalDate());
        addConverter(Instant.class, LocalTime.class, instant -> toLocalDateTime(instant).toLocalTime());
    }

    private static LocalDateTime toLocalDateTime(Instant instant) {
        return LocalDateTime.ofInstant(instant, ZoneId.systemDefault());
    }

    @Override
    public @Nullable Object convert(@Nullable Object source, @Nullable TypeDescriptor sourceType,
            TypeDescriptor targetType) {
        if (source == null) {
            return EMPTY_OPTIONALS.getOrDefault(targetType.getType(), super.convert(null, sourceType, targetType));
        }
        if (source instanceof String string) {
            rejectBlank(string, targetType.getObjectType());
        }
        Object result = super.convert(source, sourceType, targetType);
        if (isInfinite(result) && !isInfinite(source)) {
            throw new IllegalArgumentException("%s は %s の範囲を超えています".formatted(source, targetType));
        }
        return result;
    }

    private static void rejectBlank(String source, Class<?> target) {
        boolean textual = target.isAssignableFrom(String.class) || CharSequence.class.isAssignableFrom(target)
                || target == char[].class || (target == Character.class && !source.isEmpty());
        // Optional は、中身を変換するときに調べる。
        if (source.isBlank() && !textual && target != Optional.class) {
            throw new IllegalArgumentException("空文字は %s に変換できません".formatted(target.getTypeName()));
        }
        // 標準の変換は、途中の空白も取り除いて "1 2" を 12 にする。
        if (Number.class.isAssignableFrom(target) && source.strip().chars().anyMatch(Character::isWhitespace)) {
            throw new IllegalArgumentException("数値として正しくありません: " + source);
        }
    }

    private static boolean isInfinite(@Nullable Object value) {
        return (value instanceof Double d && d.isInfinite()) || (value instanceof Float f && f.isInfinite())
                || (value instanceof String s && s.contains("Infinity"));
    }

    /** 小数部のある数値や NaN を整数型へ変換するときはエラーにする。 */
    private static final class ExactNumberConverterFactory implements ConverterFactory<Number, Number> {

        private static final Set<Class<?>> INTEGRAL_TYPES =
                Set.of(Byte.class, Short.class, Integer.class, Long.class, BigInteger.class);

        @Override
        public <T extends Number> Converter<Number, T> getConverter(Class<T> targetType) {
            return source -> {
                boolean fractional = source instanceof Double || source instanceof Float || source instanceof BigDecimal;
                Number exact = fractional && INTEGRAL_TYPES.contains(targetType)
                        ? new BigDecimal(source.toString()).toBigIntegerExact()
                        : source;
                return NumberUtils.convertNumberToTargetClass(exact, targetType);
            };
        }
    }
}
