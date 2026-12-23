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
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;

import org.jspecify.annotations.Nullable;
import org.springframework.util.ObjectUtils;

import tools.jackson.core.FormatSchema;
import tools.jackson.core.JsonParser;
import tools.jackson.core.JsonToken;
import tools.jackson.core.TokenStreamFactory;
import tools.jackson.core.TreeNode;
import tools.jackson.databind.BeanProperty;
import tools.jackson.databind.DeserializationConfig;
import tools.jackson.databind.DeserializationContext;
import tools.jackson.databind.InjectableValues;
import tools.jackson.databind.JavaType;
import tools.jackson.databind.ValueDeserializer;
import tools.jackson.databind.cfg.DeserializationContexts;
import tools.jackson.databind.deser.DeserializationContextExt;
import tools.jackson.databind.deser.DeserializerCache;
import tools.jackson.databind.deser.DeserializerFactory;
import tools.jackson.databind.deser.SettableBeanProperty;
import tools.jackson.databind.deser.bean.BeanDeserializer;
import tools.jackson.databind.deser.impl.ObjectIdReader;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.jsontype.TypeDeserializer;
import tools.jackson.databind.type.LogicalType;
import tools.jackson.databind.util.AccessPattern;
import tools.jackson.databind.util.ClassUtil;
import tools.jackson.databind.util.NameTransformer;
import tools.jackson.databind.util.TokenBuffer;

/**
 * 配列・コレクション・マップを、Jackson で宣言の型へ変換する。
 *
 * <p>項目や要素に入れた Java のオブジェクトは、その項目の型のインスタンスならそのまま渡し、違えば JSON にして作り直す。
 * インスタンスまで作り直すと、JSON に出ない値が黙って失われたり、遅延読込みや循環した関連を持つ JPA のエンティティでは
 * 失敗したりするためである。
 *
 * <p>Jackson は、どの項目や要素を読むときも、先に {@code handle…Contextualization} へ読み手と宣言の型を渡す。そこで読み手を
 * 包み、独自の読み手や抽象型を含むすべての型で、同じ規則にする。
 */
final class ContainerConverter {

    /** 値をすべて JSON にして変換する。 */
    private final JsonMapper jsonMapper;

    /** Java のオブジェクトの混ざった値を変換する。 */
    private final JsonMapper mixedMapper;

    ContainerConverter(JsonMapper jsonMapper) {
        this.jsonMapper = jsonMapper;
        this.mixedMapper = jsonMapper.rebuild().deserializationContexts(new MixedContexts(jsonMapper)).build();
    }

    @Nullable Object convert(Object container, JavaType type) {
        TokenBuffer tokens = TokenBuffer.forGeneration();
        if (!write(container, tokens)) {
            return jsonMapper.convertValue(container, type);
        }
        // convertValue は、指すものが見つからない参照(@JsonIdentityInfo)を黙って null にする。
        return mixedMapper.readValue(tokens.asParser(), type);
    }

    /**
     * 値を書き出す。JSON の値に当たるもののほかは、オブジェクトのまま書き出す。
     *
     * @return オブジェクトのまま書き出したものがあったか
     */
    private boolean write(@Nullable Object value, TokenBuffer out) {
        boolean embedded = false;
        switch (value) {
            case null -> out.writeNull();
            case String string -> out.writeString(string);
            case Character character -> out.writeString(character.toString());
            case Boolean bool -> out.writeBoolean(bool);
            case Byte number -> out.writeNumber(number.intValue());
            case Short number -> out.writeNumber(number);
            case Integer number -> out.writeNumber(number);
            case Long number -> out.writeNumber(number);
            case Float number -> out.writeNumber(number);
            case Double number -> out.writeNumber(number);
            case BigInteger number -> out.writeNumber(number);
            case BigDecimal number -> out.writeNumber(number);
            // JavaScript の Date。変換先の型によって扱いを変える StrictScalarModule に渡す。
            case Instant instant -> out.writeEmbeddedObject(instant);
            case Map<?, ?> map -> {
                out.writeStartObject();
                for (Map.Entry<?, ?> entry : map.entrySet()) {
                    out.writeName(name(entry.getKey()));
                    embedded |= write(entry.getValue(), out);
                }
                out.writeEndObject();
            }
            case Collection<?> collection -> {
                out.writeStartArray();
                for (Object element : collection) {
                    embedded |= write(element, out);
                }
                out.writeEndArray();
            }
            // 中身の型は実行時に確かめられないので、これらのインスタンスをそのまま渡さず、中身を変換する。
            case Map.Entry<?, ?> entry ->
                embedded = write(Collections.singletonMap(entry.getKey(), entry.getValue()), out);
            case Optional<?> optional -> embedded = write(optional.orElse(null), out);
            case AtomicReference<?> reference -> embedded = write(reference.get(), out);
            default -> {
                if (value.getClass().isArray() && !(value instanceof byte[]) && !(value instanceof char[])) {
                    embedded = write(Arrays.asList(ObjectUtils.toObjectArray(value)), out);
                } else {
                    out.writeEmbeddedObject(value);
                    embedded = true;
                }
            }
        }
        return embedded;
    }

    private String name(@Nullable Object key) {
        if (key instanceof String string) {
            return string;
        }
        JsonParser json = toJson(Collections.singletonMap(key, null), jsonMapper);
        json.nextToken();
        return json.nextName();
    }

    /** JSON にしたもの。最初のトークンの前から始まる。 */
    private static JsonParser toJson(Object value, JsonMapper jsonMapper) {
        return jsonMapper.convertValue(value, TokenBuffer.class).asParser();
    }

    private static final class MixedContexts extends DeserializationContexts {

        private static final long serialVersionUID = 1L;

        private final transient JsonMapper jsonMapper;

        MixedContexts(JsonMapper jsonMapper) {
            this.jsonMapper = jsonMapper;
        }

        private MixedContexts(JsonMapper jsonMapper, TokenStreamFactory streamFactory,
                DeserializerFactory deserializerFactory, DeserializerCache cache) {
            super(streamFactory, deserializerFactory, cache);
            this.jsonMapper = jsonMapper;
        }

        @Override
        protected DeserializationContexts forMapper(Object mapper, TokenStreamFactory streamFactory,
                DeserializerFactory deserializerFactory, DeserializerCache cache) {
            return new MixedContexts(jsonMapper, streamFactory, deserializerFactory, cache);
        }

        @Override
        public DeserializationContextExt createContext(DeserializationConfig config, @Nullable FormatSchema schema,
                @Nullable InjectableValues injectables) {
            return new MixedContext(jsonMapper, _streamFactory, _deserializerFactory, _cache, config, schema,
                    injectables);
        }
    }

    @SuppressWarnings("unchecked") // Jackson のメソッドのオーバーライドどうしの、戻り値の型の違いによる
    private static final class MixedContext extends DeserializationContextExt {

        private final JsonMapper jsonMapper;

        MixedContext(JsonMapper jsonMapper, TokenStreamFactory streamFactory, DeserializerFactory deserializerFactory,
                DeserializerCache cache, DeserializationConfig config, @Nullable FormatSchema schema,
                @Nullable InjectableValues injectables) {
            super(streamFactory, deserializerFactory, cache, config, schema, injectables);
            this.jsonMapper = jsonMapper;
        }

        @Override
        public @Nullable ValueDeserializer<?> handlePrimaryContextualization(@Nullable ValueDeserializer<?> deserializer,
                @Nullable BeanProperty property, JavaType type) {
            return wrap(super.handlePrimaryContextualization(unwrap(deserializer), property, type), type);
        }

        @Override
        public @Nullable ValueDeserializer<?> handleSecondaryContextualization(
                @Nullable ValueDeserializer<?> deserializer, @Nullable BeanProperty property, JavaType type) {
            return wrap(super.handleSecondaryContextualization(unwrap(deserializer), property, type), type);
        }

        private @Nullable ValueDeserializer<?> wrap(@Nullable ValueDeserializer<?> deserializer, JavaType type) {
            if (deserializer == null) {
                return null;
            }
            // static でない内部クラスの項目では、Jackson が BeanDeserializer かどうかを調べるので、包めない。
            return deserializer instanceof BeanDeserializer bean && ClassUtil.isNonStaticInnerClass(type.getRawClass())
                    ? new InnerClassDeserializer(bean, jsonMapper)
                    : new MixedDeserializer(type, deserializer, jsonMapper);
        }

        private static @Nullable ValueDeserializer<?> unwrap(@Nullable ValueDeserializer<?> deserializer) {
            return deserializer instanceof MixedDeserializer mixed ? mixed.getDelegatee() : deserializer;
        }
    }

    /**
     * 宣言の型のインスタンスならそのまま渡し、違えば JSON にして元の読み手に渡す。
     *
     * <p>Jackson の {@code DelegatingDeserializer} は、扱う型を答えない({@code handledType} が null の)読み手を包めない。
     */
    private static final class MixedDeserializer extends ValueDeserializer<Object> {

        private final JavaType type;

        private final ValueDeserializer<Object> delegate;

        private final JsonMapper jsonMapper;

        /** 入れ子のオブジェクトも JSON として読む読み手か。Jackson のものでない読み手は、何を読むか分からない。 */
        private final boolean readsJsonOnly;

        @SuppressWarnings("unchecked")
        MixedDeserializer(JavaType type, ValueDeserializer<?> delegate, JsonMapper jsonMapper) {
            this.type = type;
            this.delegate = (ValueDeserializer<Object>) delegate;
            this.jsonMapper = jsonMapper;
            this.readsJsonOnly = type.isTypeOrSubTypeOf(TreeNode.class)
                    || !delegate.getClass().getName().startsWith("tools.jackson.databind.");
        }

        private boolean isAssignable(JsonParser p) {
            return p.hasToken(JsonToken.VALUE_EMBEDDED_OBJECT)
                    && type.isTypeOrSuperTypeOf(p.getEmbeddedObject().getClass());
        }

        private JsonParser json(JsonParser p, DeserializationContext context) {
            // Optional などの読み手は、同じトークンを中身の読み手に渡すので、中身の型で判定させる。
            boolean embedded = p.hasToken(JsonToken.VALUE_EMBEDDED_OBJECT) && !type.isReferenceType();
            return embedded || readsJsonOnly ? expand(p, context, jsonMapper) : p;
        }

        @Override
        public @Nullable Object deserialize(JsonParser p, DeserializationContext context) {
            return isAssignable(p) ? p.getEmbeddedObject() : delegate.deserialize(json(p, context), context);
        }

        /** 既存の値へ読み込む。戻り値が使われないこともあるので、オブジェクトを差し替えず、項目の値を写す。 */
        @Override
        public @Nullable Object deserialize(JsonParser p, DeserializationContext context, Object existing) {
            return delegate.deserialize(json(p, context), context, existing);
        }

        @Override
        public @Nullable Object deserializeWithType(JsonParser p, DeserializationContext context,
                TypeDeserializer typeDeserializer) {
            return isAssignable(p) ? p.getEmbeddedObject()
                    : delegate.deserializeWithType(json(p, context), context, typeDeserializer);
        }

        @Override
        public @Nullable Object deserializeWithType(JsonParser p, DeserializationContext context,
                TypeDeserializer typeDeserializer, Object existing) {
            return isAssignable(p) ? p.getEmbeddedObject()
                    : delegate.deserializeWithType(json(p, context), context, typeDeserializer, existing);
        }

        @Override
        public ValueDeserializer<Object> unwrappingDeserializer(DeserializationContext context,
                NameTransformer unwrapper) {
            return new MixedDeserializer(type, delegate.unwrappingDeserializer(context, unwrapper), jsonMapper);
        }

        @Override
        public ValueDeserializer<?> getDelegatee() {
            return delegate;
        }

        @Override
        public Class<?> handledType() {
            Class<?> handledType = delegate.handledType();
            return handledType == null ? type.getRawClass() : handledType;
        }

        @Override
        public @Nullable LogicalType logicalType() {
            return delegate.logicalType();
        }

        @Override
        public boolean isCachable() {
            return delegate.isCachable();
        }

        @Override
        public @Nullable Collection<Object> getKnownPropertyNames() {
            return delegate.getKnownPropertyNames();
        }

        @Override
        public @Nullable Object getNullValue(DeserializationContext context) {
            return delegate.getNullValue(context);
        }

        @Override
        public AccessPattern getNullAccessPattern() {
            return delegate.getNullAccessPattern();
        }

        @Override
        public @Nullable Object getAbsentValue(DeserializationContext context) {
            return delegate.getAbsentValue(context);
        }

        @Override
        public @Nullable Object getEmptyValue(DeserializationContext context) {
            return delegate.getEmptyValue(context);
        }

        @Override
        public AccessPattern getEmptyAccessPattern() {
            return delegate.getEmptyAccessPattern();
        }

        @Override
        public @Nullable ObjectIdReader getObjectIdReader(DeserializationContext context) {
            return delegate.getObjectIdReader(context);
        }

        @Override
        public @Nullable SettableBeanProperty findBackReference(String name) {
            return delegate.findBackReference(name);
        }

        @Override
        public @Nullable Boolean supportsUpdate(DeserializationConfig config) {
            return delegate.supportsUpdate(config);
        }
    }

    /** static でない内部クラスの読み手。外側のオブジェクトと結び付いた既存の値へ、項目の値を写す。 */
    private static final class InnerClassDeserializer extends BeanDeserializer {

        private final JsonMapper jsonMapper;

        InnerClassDeserializer(BeanDeserializer source, JsonMapper jsonMapper) {
            super(source);
            this.jsonMapper = jsonMapper;
        }

        @Override
        public Object deserialize(JsonParser p, DeserializationContext context, Object existing) {
            return super.deserialize(
                    p.hasToken(JsonToken.VALUE_EMBEDDED_OBJECT) ? expand(p, context, jsonMapper) : p, context, existing);
        }
    }

    /** 今の値を、含まれる Java のオブジェクトをすべて JSON にして読み直す。 */
    private static JsonParser expand(JsonParser p, DeserializationContext context, JsonMapper jsonMapper) {
        TokenBuffer expanded = context.bufferForInputBuffering(p);
        int depth = 0;
        if (p.hasToken(JsonToken.PROPERTY_NAME)) {
            // 型を示す項目を読んだ後は、オブジェクトの途中から渡される。
            expanded.writeStartObject();
            depth++;
        }
        while (true) {
            if (p.hasToken(JsonToken.VALUE_EMBEDDED_OBJECT)) {
                // 単独で書き出すと型を示す項目が付くことがあるので、配列の要素として書き出して取り出す。
                JsonParser json = toJson(Collections.singletonList(p.getEmbeddedObject()), jsonMapper);
                json.nextToken();
                json.nextToken();
                expanded.copyCurrentStructure(json);
            } else {
                expanded.copyCurrentEvent(p);
                depth += p.currentToken().isStructStart() ? 1 : p.currentToken().isStructEnd() ? -1 : 0;
            }
            if (depth <= 0) {
                return expanded.asParserOnFirstToken(context);
            }
            p.nextToken();
        }
    }
}
