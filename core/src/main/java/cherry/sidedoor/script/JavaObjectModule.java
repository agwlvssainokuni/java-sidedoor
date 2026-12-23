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

import java.time.Instant;

import org.jspecify.annotations.Nullable;

import tools.jackson.core.JsonGenerator;
import tools.jackson.core.JsonParser;
import tools.jackson.core.JsonToken;
import tools.jackson.databind.BeanDescription;
import tools.jackson.databind.DeserializationConfig;
import tools.jackson.databind.DeserializationContext;
import tools.jackson.databind.JavaType;
import tools.jackson.databind.SerializationConfig;
import tools.jackson.databind.SerializationContext;
import tools.jackson.databind.ValueDeserializer;
import tools.jackson.databind.ValueSerializer;
import tools.jackson.databind.deser.DeserializationProblemHandler;
import tools.jackson.databind.deser.ValueDeserializerModifier;
import tools.jackson.databind.deser.std.DelegatingDeserializer;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.jsontype.TypeSerializer;
import tools.jackson.databind.module.SimpleModule;
import tools.jackson.databind.ser.ValueSerializerModifier;

/**
 * オブジェクトの項目などに入れた Java のオブジェクトを、変換先の型のインスタンスならそのまま渡すための Jackson のモジュール。
 *
 * <p>JSON にして作り直すと、{@code @JsonIgnore} の項目が失われたり、遅延読込みや循環した関連を持つ JPA のエンティティでは
 * 失敗したりする。
 */
final class JavaObjectModule extends SimpleModule {

    private static final long serialVersionUID = 1L;

    private final transient JsonMapper copyingMapper;

    /** @param copyingMapper 変換先の型のインスタンスでないものを、JSON にして作り直すためのもの */
    JavaObjectModule(JsonMapper copyingMapper) {
        this.copyingMapper = copyingMapper;
        setSerializerModifier(new EmbeddingSerializerModifier());
        setDeserializerModifier(new EmbeddedObjectDeserializerModifier(copyingMapper));
    }

    @Override
    public void setupModule(SetupContext context) {
        super.setupModule(context);
        context.addHandler(new EmbeddedObjectHandler(copyingMapper));
    }

    /** 数値や日時などの Java 標準の型と列挙型は、変換の規則が効くよう、JSON の値のまま扱う。 */
    private static final class EmbeddingSerializerModifier extends ValueSerializerModifier {

        private static final long serialVersionUID = 1L;

        @Override
        public ValueSerializer<?> modifySerializer(SerializationConfig config, BeanDescription.Supplier bean,
                ValueSerializer<?> serializer) {
            Class<?> type = bean.getBeanClass();
            return type.getName().startsWith("java.") || Enum.class.isAssignableFrom(type) ? serializer
                    : new EmbeddingSerializer();
        }
    }

    private static final class EmbeddingSerializer extends ValueSerializer<Object> {

        @Override
        public void serialize(Object value, JsonGenerator gen, SerializationContext context) {
            gen.writeEmbeddedObject(value);
        }

        @Override
        public void serializeWithType(Object value, JsonGenerator gen, SerializationContext context,
                TypeSerializer typeSerializer) {
            serialize(value, gen, context);
        }
    }

    private static final class EmbeddedObjectDeserializerModifier extends ValueDeserializerModifier {

        private static final long serialVersionUID = 1L;

        private final transient JsonMapper copyingMapper;

        EmbeddedObjectDeserializerModifier(JsonMapper copyingMapper) {
            this.copyingMapper = copyingMapper;
        }

        @Override
        public ValueDeserializer<?> modifyDeserializer(DeserializationConfig config, BeanDescription.Supplier bean,
                ValueDeserializer<?> deserializer) {
            return new EmbeddedObjectDeserializer(bean.getType(), copyingMapper, deserializer);
        }
    }

    private static final class EmbeddedObjectDeserializer extends DelegatingDeserializer {

        private final JavaType type;

        private final JsonMapper copyingMapper;

        EmbeddedObjectDeserializer(JavaType type, JsonMapper copyingMapper, ValueDeserializer<?> delegate) {
            super(delegate);
            this.type = type;
            this.copyingMapper = copyingMapper;
        }

        @Override
        protected ValueDeserializer<?> newDelegatingInstance(ValueDeserializer<?> delegate) {
            return new EmbeddedObjectDeserializer(type, copyingMapper, delegate);
        }

        @Override
        public @Nullable Object deserialize(JsonParser p, DeserializationContext context) {
            // JavaScript の Date から得た Instant は、元の読み手が既定のタイムゾーンで変換する。
            return p.hasToken(JsonToken.VALUE_EMBEDDED_OBJECT) && !(p.getEmbeddedObject() instanceof Instant)
                    ? convert(p.getEmbeddedObject(), type, copyingMapper)
                    : super.deserialize(p, context);
        }
    }

    /** コレクションやマップの項目に、ほかの Java のオブジェクトを入れたとき。 */
    private static final class EmbeddedObjectHandler extends DeserializationProblemHandler {

        private final JsonMapper copyingMapper;

        EmbeddedObjectHandler(JsonMapper copyingMapper) {
            this.copyingMapper = copyingMapper;
        }

        @Override
        public @Nullable Object handleUnexpectedToken(DeserializationContext context, JavaType targetType,
                JsonToken token, JsonParser p, String failureMessage) {
            return token == JsonToken.VALUE_EMBEDDED_OBJECT
                    ? convert(p.getEmbeddedObject(), targetType, copyingMapper) : NOT_HANDLED;
        }
    }

    private static @Nullable Object convert(Object value, JavaType type, JsonMapper copyingMapper) {
        return type.isTypeOrSuperTypeOf(value.getClass()) ? value : copyingMapper.convertValue(value, type);
    }
}
