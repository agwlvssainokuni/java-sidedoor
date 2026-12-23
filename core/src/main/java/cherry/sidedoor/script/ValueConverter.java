package cherry.sidedoor.script;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.util.Collection;
import java.util.Map;
import java.util.Set;
import java.util.stream.Stream;

import org.jspecify.annotations.Nullable;
import org.springframework.boot.convert.ApplicationConversionService;
import org.springframework.core.MethodParameter;
import org.springframework.core.ResolvableType;
import org.springframework.core.convert.ConversionService;
import org.springframework.core.convert.TypeDescriptor;
import org.springframework.core.convert.converter.Converter;
import org.springframework.core.convert.converter.ConverterFactory;
import org.springframework.util.ClassUtils;
import org.springframework.util.NumberUtils;

import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JavaType;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.type.TypeFactory;

/** スクリプトから得た値を、メソッドの引数や戻り値の宣言の型へ変換する。 */
public class ValueConverter {

    /** 型変数が自身を参照する({@code T extends Comparable<T>})ときに、型の展開を打ち切る深さ。 */
    private static final int MAX_TYPE_DEPTH = 10;

    private final ConversionService conversionService = strictConversionService();

    private final JsonMapper jsonMapper;

    public ValueConverter(@Nullable ClassLoader classLoader) {
        // 項目名の書き間違いに気付けるよう、未知の項目はエラーにする。
        this.jsonMapper = JsonMapper.builder()
                .findAndAddModules(classLoader)
                .disable(DeserializationFeature.ACCEPT_FLOAT_AS_INT)
                .enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
                .enable(DeserializationFeature.FAIL_ON_NULL_FOR_PRIMITIVES)
                .build();
    }

    /**
     * 値を変換する。
     *
     * @param target 変換先の引数または戻り値。総称型の解決に使うクラスは {@link MethodParameter#withContainingClass} で指定する
     * @throws ValueConversionException 変換できないとき
     */
    public @Nullable Object convert(@Nullable Object value, MethodParameter target) {
        ResolvableType type = ResolvableType.forMethodParameter(target);
        Class<?> rawType = target.getParameterType();
        if (value == null) {
            if (rawType.isPrimitive()) {
                throw new ValueConversionException("null は %s に変換できません".formatted(rawType), null);
            }
            return null;
        }
        if (!isContainer(value) && ClassUtils.resolvePrimitiveIfNecessary(rawType).isInstance(value)) {
            return value;
        }

        RuntimeException failure = null;
        TypeDescriptor source = TypeDescriptor.forObject(value);
        TypeDescriptor destination = descriptor(type, target);
        if (conversionService.canConvert(source, destination)) {
            try {
                return conversionService.convert(value, source, destination);
            } catch (RuntimeException e) {
                failure = e;
            }
        }
        try {
            return jsonMapper.convertValue(value, javaType(type, jsonMapper.getTypeFactory(), 0));
        } catch (RuntimeException | StackOverflowError e) {
            if (failure != null) {
                e.addSuppressed(failure);
            }
            throw new ValueConversionException(
                    "%s の値を %s に変換できません: %s".formatted(value.getClass().getTypeName(), type, e.getMessage()), e);
        }
    }

    /** 値が黙って変わる変換(小数の切り捨て、並びの先頭だけを取り出すなど)を除いた変換サービスを作る。 */
    private static ConversionService strictConversionService() {
        ApplicationConversionService service = new ApplicationConversionService();
        for (Class<?> source : new Class<?>[] {Collection.class, Object[].class}) {
            service.removeConvertible(source, Object.class);
            service.removeConvertible(source, String.class);
        }
        service.addConverterFactory(new ExactNumberConverterFactory());
        return service;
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

    private static boolean isContainer(Object value) {
        return value instanceof Collection || value instanceof Map || value.getClass().isArray();
    }

    /**
     * {@code Iterable} は要素の型まで変換されるよう、{@code Collection} とみなす。{@link ConversionService} は
     * {@code Iterable} を要素のある型として扱わず、要素を変換しないまま渡してしまう。
     */
    private static TypeDescriptor descriptor(ResolvableType type, MethodParameter target) {
        if (type.toClass() == Iterable.class) {
            ResolvableType collection = ResolvableType.forClassWithGenerics(Collection.class, type.getGeneric(0));
            return new TypeDescriptor(collection, null, target.getParameterAnnotations());
        }
        return new TypeDescriptor(target);
    }

    /** 型変数の上限({@code <S extends T>} など)まで解決した型を、Jackson の型にする。 */
    private static JavaType javaType(ResolvableType type, TypeFactory typeFactory, int depth) {
        if (depth > MAX_TYPE_DEPTH) {
            return typeFactory.constructType(Object.class);
        }
        if (type.isArray()) {
            return typeFactory.constructArrayType(javaType(type.getComponentType(), typeFactory, depth + 1));
        }
        ResolvableType[] generics = type.getGenerics();
        if (generics.length == 0) {
            return typeFactory.constructType(type.toClass());
        }
        return typeFactory.constructParametricType(type.toClass(), Stream.of(generics)
                .map(generic -> javaType(generic, typeFactory, depth + 1))
                .toArray(JavaType[]::new));
    }
}
