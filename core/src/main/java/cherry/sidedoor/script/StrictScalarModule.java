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
import java.util.List;
import java.util.Set;

import org.jspecify.annotations.Nullable;
import org.springframework.core.convert.ConversionService;
import org.springframework.util.ClassUtils;

import tools.jackson.core.JsonGenerator;
import tools.jackson.core.JsonParser;
import tools.jackson.core.JsonToken;
import tools.jackson.databind.BeanDescription;
import tools.jackson.databind.BeanProperty;
import tools.jackson.databind.DeserializationConfig;
import tools.jackson.databind.DeserializationContext;
import tools.jackson.databind.SerializationContext;
import tools.jackson.databind.ValueDeserializer;
import tools.jackson.databind.deser.ValueDeserializerModifier;
import tools.jackson.databind.deser.std.DelegatingDeserializer;
import tools.jackson.databind.deser.std.StdScalarDeserializer;
import tools.jackson.databind.module.SimpleModule;
import tools.jackson.databind.ser.std.StdSerializer;
import tools.jackson.databind.type.ArrayType;
import tools.jackson.databind.util.TokenBuffer;

/**
 * オブジェクトの項目も、引数そのものと同じ規則で変換するための Jackson のモジュール。
 *
 * <p>Jackson 自身の変換は、範囲を超える数値や時差のある日時を黙って変えることがあるため、数値・真偽値・日時は
 * {@link ConversionService} に任せる。
 */
final class StrictScalarModule extends SimpleModule {

    private static final long serialVersionUID = 1L;

    private static final Set<Class<?>> STRICT_TYPES = Set.of(Byte.class, Short.class, Integer.class, Long.class,
            Float.class, Double.class, BigInteger.class, BigDecimal.class, Boolean.class, LocalDate.class,
            LocalDateTime.class, LocalTime.class);

    StrictScalarModule(ConversionService conversionService) {
        addSerializer(new InstantSerializer());
        setDeserializerModifier(new ScalarDeserializerModifier(conversionService));
    }

    /** 変換先の型によって扱いを変えられるよう、文字列にせずそのまま渡す。 */
    private static final class InstantSerializer extends StdSerializer<Instant> {

        InstantSerializer() {
            super(Instant.class);
        }

        @Override
        public void serialize(Instant value, JsonGenerator gen, SerializationContext context) {
            gen.writeEmbeddedObject(value);
        }
    }

    private static final class ScalarDeserializerModifier extends ValueDeserializerModifier {

        private static final long serialVersionUID = 1L;

        private final transient ConversionService conversionService;

        ScalarDeserializerModifier(ConversionService conversionService) {
            this.conversionService = conversionService;
        }

        @Override
        public ValueDeserializer<?> modifyDeserializer(DeserializationConfig config, BeanDescription.Supplier bean,
                ValueDeserializer<?> deserializer) {
            return deserializer instanceof StdScalarDeserializer
                    ? new ScalarDeserializer(bean.getBeanClass(), conversionService, deserializer, false)
                    : deserializer;
        }

        @Override
        public ValueDeserializer<?> modifyArrayDeserializer(DeserializationConfig config, ArrayType type,
                BeanDescription.Supplier bean, ValueDeserializer<?> deserializer) {
            Class<?> component = type.getRawClass().getComponentType();
            return component.isPrimitive() && component != char.class
                    ? new ScalarDeserializer(type.getRawClass(), conversionService, deserializer, false)
                    : deserializer;
        }
    }

    /** 単独の値と、プリミティブ型の配列を読む。 */
    private static final class ScalarDeserializer extends DelegatingDeserializer {

        private final Class<?> type;

        private final ConversionService conversionService;

        /** {@code @JsonFormat} で書式が指定されているか。そのときは、文字列を書式どおりに読む。 */
        private final boolean formatted;

        ScalarDeserializer(Class<?> type, ConversionService conversionService, ValueDeserializer<?> delegate,
                boolean formatted) {
            super(delegate);
            this.type = type;
            this.conversionService = conversionService;
            this.formatted = formatted;
        }

        @Override
        protected ValueDeserializer<?> newDelegatingInstance(ValueDeserializer<?> delegate) {
            return new ScalarDeserializer(type, conversionService, delegate, formatted);
        }

        @Override
        public ValueDeserializer<?> createContextual(DeserializationContext context, @Nullable BeanProperty property) {
            boolean hasPattern = property != null
                    && property.findPropertyFormat(context.getConfig(), type).hasPattern();
            return new ScalarDeserializer(type, conversionService,
                    context.handleSecondaryContextualization(getDelegatee(), property, context.constructType(type)),
                    hasPattern);
        }

        @Override
        public @Nullable Object deserialize(JsonParser p, DeserializationContext context) {
            Object value = scalar(p);
            if (type.isArray() && p.hasToken(JsonToken.START_ARRAY)) {
                return conversionService.convert(context.readValue(p, List.class), type);
            }
            if (value instanceof String string && string.isBlank() && type.isArray()) {
                return conversionService.convert(string, type);
            }
            if (value != null && STRICT_TYPES.contains(ClassUtils.resolvePrimitiveIfNecessary(type))
                    && !(formatted && value instanceof String)) {
                return conversionService.convert(value, type);
            }
            return value instanceof Instant instant ? fromInstant(instant, p, context) : super.deserialize(p, context);
        }

        private static @Nullable Object scalar(JsonParser p) {
            return switch (p.currentToken()) {
                case VALUE_STRING -> p.getString();
                case VALUE_NUMBER_INT, VALUE_NUMBER_FLOAT -> p.getNumberValue();
                case VALUE_TRUE, VALUE_FALSE -> p.getBooleanValue();
                case VALUE_EMBEDDED_OBJECT -> p.getEmbeddedObject();
                default -> null;
            };
        }

        /** 時点を表すほかの型などは、ISO 形式の文字列から読ませる。 */
        private @Nullable Object fromInstant(Instant instant, JsonParser p, DeserializationContext context) {
            if (type.isInstance(instant)) {
                return instant;
            }
            TokenBuffer buffer = context.bufferForInputBuffering(p);
            buffer.writeString(instant.toString());
            return super.deserialize(buffer.asParserOnFirstToken(context), context);
        }
    }
}
