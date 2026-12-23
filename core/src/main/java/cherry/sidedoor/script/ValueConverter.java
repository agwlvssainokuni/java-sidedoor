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

import java.util.Collection;
import java.util.Map;
import java.util.stream.Stream;

import org.jspecify.annotations.Nullable;
import org.springframework.core.MethodParameter;
import org.springframework.core.ResolvableType;
import org.springframework.core.convert.ConversionService;
import org.springframework.core.convert.TypeDescriptor;
import org.springframework.util.ClassUtils;

import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JacksonModule;
import tools.jackson.databind.JavaType;
import tools.jackson.databind.cfg.CoercionAction;
import tools.jackson.databind.cfg.CoercionInputShape;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.type.TypeFactory;

/** スクリプトから得た値を、メソッドの引数や戻り値の宣言の型へ変換する。 */
public class ValueConverter {

    /** 型変数が自身を参照する({@code T extends Comparable<T>})ときに、型の展開を打ち切る深さ。 */
    private static final int MAX_TYPE_DEPTH = 10;

    private final ConversionService conversionService = new StrictConversionService();

    private final JsonMapper jsonMapper;

    public ValueConverter(@Nullable ClassLoader classLoader) {
        // 先に加えたモジュールほど、読み書きの処理の外側になる。
        JacksonModule scalars = new StrictScalarModule(conversionService);
        JsonMapper copyingMapper = jsonMapper(classLoader, scalars);
        this.jsonMapper = jsonMapper(classLoader, new JavaObjectModule(copyingMapper), scalars);
    }

    private static JsonMapper jsonMapper(@Nullable ClassLoader classLoader, JacksonModule... modules) {
        // 書き間違いに気付けるよう、未知の項目と空文字はエラーにする。
        return JsonMapper.builder()
                .findAndAddModules(classLoader)
                .addModules(modules)
                .withCoercionConfigDefaults(
                        config -> config.setCoercion(CoercionInputShape.EmptyString, CoercionAction.Fail))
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
        String typeName = type.toString();
        try {
            JavaType javaType = javaType(type, jsonMapper.getTypeFactory(), 0);
            typeName = typeName(javaType);
            return jsonMapper.convertValue(value, javaType);
        } catch (RuntimeException | StackOverflowError e) {
            if (failure != null) {
                e.addSuppressed(failure);
            }
            throw new ValueConversionException(
                    "%s の値を %s に変換できません: %s".formatted(value.getClass().getTypeName(), typeName, e.getMessage()),
                    e);
        }
    }

    /** メッセージに使う型の名前。{@link ResolvableType} の文字列表現では、型変数が {@code ?} になる。 */
    private static String typeName(JavaType type) {
        return type.isArrayType() ? typeName(type.getContentType()) + "[]" : type.toCanonical();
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
