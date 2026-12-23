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
import java.nio.CharBuffer;
import java.sql.Timestamp;
import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Supplier;
import java.util.stream.Stream;

import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.core.MethodParameter;
import org.springframework.util.ReflectionUtils;

import com.fasterxml.jackson.annotation.JsonFormat;
import com.fasterxml.jackson.annotation.JsonIdentityInfo;
import com.fasterxml.jackson.annotation.JsonMerge;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.annotation.JsonSubTypes;
import com.fasterxml.jackson.annotation.JsonTypeInfo;
import com.fasterxml.jackson.annotation.JsonUnwrapped;
import com.fasterxml.jackson.annotation.ObjectIdGenerators;

import tools.jackson.core.JsonGenerator;
import tools.jackson.core.JsonParser;
import tools.jackson.databind.DeserializationContext;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.SerializationContext;
import tools.jackson.databind.ValueDeserializer;
import tools.jackson.databind.annotation.JsonDeserialize;
import tools.jackson.databind.annotation.JsonPOJOBuilder;
import tools.jackson.databind.annotation.JsonSerialize;
import tools.jackson.databind.deser.std.StdDeserializer;
import tools.jackson.databind.node.ObjectNode;
import tools.jackson.databind.ser.std.StdSerializer;

/** オブジェクトの項目や配列の要素に、Java のオブジェクトを入れたときの変換。Jackson の注釈の付いた型でも規則が変わらないこと。 */
class JavaObjectConversionTest {

    record Dto(@Nullable Long val, @Nullable String name) {
    }

    /** 組み立て用のクラスから作る型。Lombok の {@code @Jacksonized @Builder} など。 */
    @JsonDeserialize(builder = Built.Builder.class)
    record Built(int x) {

        @JsonPOJOBuilder(withPrefix = "")
        static class Builder {

            private int x;

            Builder x(int x) {
                this.x = x;
                return this;
            }

            Built build() {
                return new Built(x);
            }
        }
    }

    /** 独自の読み手を持つ型。木として読むので、項目がなければ 0 になる。 */
    @JsonDeserialize(using = PointDeserializer.class)
    record Point(int x, int y, @Nullable String label) {
    }

    static class PointDeserializer extends StdDeserializer<Point> {

        PointDeserializer() {
            super(Point.class);
        }

        @Override
        public Point deserialize(JsonParser p, DeserializationContext context) {
            JsonNode node = context.readTree(p);
            return new Point(node.path("x").asInt(0), node.path("y").asInt(0), node.at("/dto/name").asString(null));
        }
    }

    record Plain(int x) {
    }

    static class PlainDeserializer extends StdDeserializer<Plain> {

        PlainDeserializer() {
            super(Plain.class);
        }

        @Override
        public Plain deserialize(JsonParser p, DeserializationContext context) {
            return new Plain(context.readTree(p).path("x").asInt(-1));
        }
    }

    @JsonDeserialize(using = MarkDeserializer.class)
    interface Mark {
    }

    /** {@code StdDeserializer} を継承せず、扱う型を答えない読み手。 */
    @JsonDeserialize(using = PlainestDeserializer.class)
    record Plainest(int x) {
    }

    static class PlainestDeserializer extends ValueDeserializer<Plainest> {

        @Override
        public Plainest deserialize(JsonParser p, DeserializationContext context) {
            return new Plainest(context.readTree(p).path("x").asInt(-1));
        }
    }

    record StarMark(int size) implements Mark {
    }

    static class MarkDeserializer extends StdDeserializer<Mark> {

        MarkDeserializer() {
            super(Mark.class);
        }

        @Override
        public Mark deserialize(JsonParser p, DeserializationContext context) {
            return new StarMark(context.readTree(p).path("size").asInt(-1));
        }
    }

    record CustomHolder(Point point, List<Point> points, Mark mark,
            @JsonDeserialize(using = PlainDeserializer.class) Plain plain,
            @JsonDeserialize(contentUsing = PlainDeserializer.class) List<Plain> plains, List<Plainest> plainests) {
    }

    record NodeHolder(JsonNode node, ObjectNode object) {
    }

    @JsonTypeInfo(use = JsonTypeInfo.Id.NAME, property = "kind")
    @JsonSubTypes(@JsonSubTypes.Type(value = Circle.class, name = "circle"))
    interface Shape {
    }

    record Circle(int r) implements Shape {
    }

    @JsonTypeInfo(use = JsonTypeInfo.Id.NAME, include = JsonTypeInfo.As.WRAPPER_OBJECT)
    @JsonSubTypes(@JsonSubTypes.Type(value = WrappedImpl.class, name = "w"))
    interface Wrapped {
    }

    record WrappedImpl(int x) implements Wrapped {
    }

    @JsonTypeInfo(use = JsonTypeInfo.Id.NAME, include = JsonTypeInfo.As.EXISTING_PROPERTY, property = "kind")
    @JsonSubTypes(@JsonSubTypes.Type(value = ExistingImpl.class, name = "e"))
    interface Existing {

        String kind();
    }

    record ExistingImpl(@JsonProperty String kind, int x) implements Existing {
    }

    @JsonTypeInfo(use = JsonTypeInfo.Id.DEDUCTION)
    @JsonSubTypes(@JsonSubTypes.Type(DeducedImpl.class))
    interface Deduced {
    }

    record DeducedImpl(int x) implements Deduced {
    }

    record PolymorphicHolder(Shape shape, List<Shape> shapes, Map<String, Shape> map, Wrapped wrapped,
            Existing existing, Deduced deduced, Optional<Shape> optional) {
    }

    static class Mergeable {

        public int a = 1;

        public int b = 2;
    }

    static class MergeHolder {

        @JsonMerge
        public Mergeable merged = new Mergeable();

        @JsonMerge
        public List<Dto> list = new ArrayList<>(List.of(new Dto(0L, "initial")));
    }

    static class Outer {

        public @Nullable Inner inner;

        public @Nullable Object other;

        @SuppressWarnings("ClassCanBeStatic") // static でない内部クラスを試すため
        class Inner {

            public int x;

            public Inner() {
            }
        }
    }

    interface Code {
    }

    enum Color implements Code {
        RED, GREEN
    }

    /** 名前だけを書き出す型。 */
    @JsonSerialize(using = SecretSerializer.class)
    record Secret(String name, String password) {
    }

    static class SecretSerializer extends StdSerializer<Secret> {

        SecretSerializer() {
            super(Secret.class);
        }

        @Override
        public void serialize(Secret value, JsonGenerator gen, SerializationContext context) {
            gen.writeStartObject();
            gen.writeStringProperty("name", value.name());
            gen.writeEndObject();
        }
    }

    @JsonDeserialize(as = DefaultParty.class)
    interface Party {
    }

    record DefaultParty(String name) implements Party {
    }

    record OtherParty(String name) implements Party {
    }

    @SuppressWarnings("ArrayRecordComponent") // 配列の項目への変換を試すため
    record Values(Object object, ZonedDateTime zoned, OffsetDateTime offset, Timestamp timestamp, Date date,
            Exception exception, Code code, Secret secret, Party party, Supplier<String> supplier, CharSequence chars,
            LocalDate day, String text, Long number, Optional<Dto> optional, Map.Entry<String, Long> entry,
            byte[] bytes) {
    }

    record Address(String city, Object extra) {
    }

    static class Person {

        public String name = "";

        @JsonUnwrapped(prefix = "a_")
        public @Nullable Address address;
    }

    @JsonFormat(shape = JsonFormat.Shape.ARRAY)
    record Pair(Dto first, Object second) {
    }

    @SuppressWarnings("unused")
    interface Targets {

        List<Built> builtList();

        Map<String, Built> builtMap();

        CustomHolder customHolder();

        List<Point> pointList();

        NodeHolder nodeHolder();

        JsonNode node();

        PolymorphicHolder polymorphicHolder();

        List<Shape> shapeList();

        Shape[] shapeArray();

        MergeHolder mergeHolder();

        Outer outer();

        Values values();

        Person person();

        List<Pair> pairList();

        NodesHolder nodesHolder();
    }

    private final ValueConverter converter = new ValueConverter(getClass().getClassLoader());

    @SuppressWarnings({ "unchecked", "TypeParameterUnusedInFormals" })
    private <T> T convert(Object value, String target) {
        return (T) converter.convert(value,
                new MethodParameter(ReflectionUtils.findMethod(Targets.class, target), -1));
    }

    /** {@code Values} の1つの項目に入れて、取り出す。 */
    private @Nullable Object throughValues(String component, Object value) throws ReflectiveOperationException {
        Values values = convert(Map.of(component, value), "values");
        return Values.class.getDeclaredMethod(component).invoke(values);
    }

    @Test
    void 組み立て用のクラスから作る型() {
        Built built = new Built(5);
        List<Built> list = convert(List.of(built, Map.of("x", 6)), "builtList");
        assertThat(list).hasOnlyElementsOfType(Built.class).containsExactly(built, new Built(6));
        assertThat(list.getFirst()).isSameAs(built);
        Map<String, Built> map = convert(Map.of("a", built, "b", Map.of("x", 6)), "builtMap");
        assertThat(map).containsExactlyInAnyOrderEntriesOf(Map.of("a", built, "b", new Built(6)));
        // 別の型のオブジェクトからは作り直す。
        assertThat(this.<List<Built>>convert(List.of(new Plain(7), Map.of("x", 6)), "builtList"))
                .containsExactly(new Built(7), new Built(6));
    }

    @Test
    void 独自の読み手を持つ型() {
        Point point = new Point(1, 2, null);
        Mark mark = new StarMark(3);
        Plain plain = new Plain(4);
        CustomHolder holder = convert(Map.of("point", point, "points", List.of(point), "mark", mark, "plain", plain,
                "plains", List.of(plain)), "customHolder");
        assertThat(holder.point()).isSameAs(point);
        assertThat(holder.points()).containsExactly(point);
        assertThat(holder.mark()).isSameAs(mark);
        assertThat(holder.plain()).isSameAs(plain);
        assertThat(holder.plains()).containsExactly(plain);
        assertThat(this.<List<Point>>convert(List.of(point, Map.of("x", 3, "y", 4)), "pointList"))
                .containsExactly(point, new Point(3, 4, null));
    }

    @Test
    void 扱う型を答えない読み手を持つ型() {
        Plainest plainest = new Plainest(1);
        CustomHolder holder = convert(Map.of("plainests", List.of(plainest, Map.of("x", 2))), "customHolder");
        assertThat(holder.plainests()).containsExactly(plainest, new Plainest(2));
        assertThat(holder.plainests().getFirst()).isSameAs(plainest);
    }

    /** 独自の読み手は、入れ子のオブジェクトも JSON として読もうとする。 */
    @Test
    void 独自の読み手にはJavaのオブジェクトもJSONにして渡す() {
        Object literal = Map.of("x", 1, "dto", new Dto(1L, "a"));
        assertThat(this.<CustomHolder>convert(Map.of("point", literal, "points", List.of(literal)), "customHolder"))
                .extracting(CustomHolder::point, CustomHolder::points)
                .containsExactly(new Point(1, 0, "a"), List.of(new Point(1, 0, "a")));
        assertThat(this.<CustomHolder>convert(Map.of("mark", new Plain(1), "plain", new StarMark(1)), "customHolder"))
                .extracting(CustomHolder::mark, CustomHolder::plain).containsExactly(new StarMark(-1), new Plain(-1));
    }

    @Test
    void JsonNodeへは入れ子もJSONにする() {
        Dto dto = new Dto(1L, "a");
        NodeHolder holder = convert(Map.of("node", dto, "object", Map.of("list", List.of(dto))), "nodeHolder");
        assertThat(holder.node().isObject()).isTrue();
        assertThat(holder.node().get("val").intValue()).isEqualTo(1);
        assertThat(holder.object().at("/list/0/name").stringValue()).isEqualTo("a");
        JsonNode top = convert(Map.of("a", dto), "node");
        assertThat(top.at("/a/name").stringValue()).isEqualTo("a");
        assertThat(this.<NodeHolder>convert(Map.of("node", top), "nodeHolder").node()).isSameAs(top);
    }

    @Test
    void 型を示す項目のある型() {
        Circle circle = new Circle(1);
        Wrapped wrapped = new WrappedImpl(2);
        Existing existing = new ExistingImpl("e", 3);
        Deduced deduced = new DeducedImpl(4);
        PolymorphicHolder holder = convert(Map.of("shape", circle, "shapes", List.of(circle), "map",
                Map.of("k", circle), "wrapped", wrapped, "existing", existing, "deduced", deduced),
                "polymorphicHolder");
        assertThat(holder.shape()).isSameAs(circle);
        assertThat(holder.shapes()).containsExactly(circle);
        assertThat(holder.map()).containsEntry("k", circle);
        assertThat(holder.wrapped()).isSameAs(wrapped);
        assertThat(holder.existing()).isSameAs(existing);
        assertThat(holder.deduced()).isSameAs(deduced);

        List<Object> mixed = List.of(circle, Map.of("kind", "circle", "r", 9));
        assertThat(this.<List<Shape>>convert(mixed, "shapeList")).containsExactly(circle, new Circle(9));
        assertThat(this.<Shape[]>convert(mixed, "shapeArray")).containsExactly(circle, new Circle(9));
    }

    /** 既存の値へ読み込む項目なので、同じオブジェクトには差し替えず、項目の値を写す。 */
    @Test
    void 既存の値へ読み込む項目() {
        Mergeable source = new Mergeable();
        source.a = 7;
        source.b = 8;
        Dto dto = new Dto(1L, "a");
        MergeHolder holder = convert(Map.of("merged", source, "list", List.of(dto)), "mergeHolder");
        assertThat(holder.merged.a).isEqualTo(7);
        assertThat(holder.merged.b).isEqualTo(8);
        assertThat(holder.list).containsExactly(new Dto(0L, "initial"), dto);
    }

    @Test
    void staticでない内部クラスの項目() {
        Outer literal = convert(Map.of("inner", Map.of("x", 1)), "outer");
        assertThat(literal.inner.x).isEqualTo(1);

        Dto dto = new Dto(1L, "a");
        Outer mixed = convert(Map.of("inner", Map.of("x", 1), "other", dto), "outer");
        assertThat(mixed.inner.x).isEqualTo(1);
        assertThat(mixed.other).isSameAs(dto);

        // 外側のオブジェクトと結び付いた新しいものを作って、値を写す。
        Outer copied = convert(Map.of("inner", literal.inner), "outer");
        assertThat(copied.inner.x).isEqualTo(1);
        assertThat(this.<Outer>convert(Map.of("inner", new Plain(2)), "outer").inner.x).isEqualTo(2);
        assertThatExceptionOfType(ValueConversionException.class)
                .isThrownBy(() -> convert(Map.of("inner", dto), "outer"));
    }

    static Stream<Object[]> valuesPassedAsIs() {
        ZonedDateTime zoned = ZonedDateTime.parse("2026-01-02T03:04:05.123456789+09:00[Asia/Tokyo]");
        Supplier<String> supplier = () -> "a";
        return Stream.of(new Object[][] { { "zoned", zoned }, { "offset", zoned.toOffsetDateTime() },
                { "timestamp", Timestamp.valueOf("2026-01-02 03:04:05.123456789") },
                { "date", Timestamp.valueOf("2026-01-02 03:04:05.123456789") },
                { "exception", new IllegalStateException("a") }, { "code", Color.RED },
                { "secret", new Secret("a", "p") }, { "party", new OtherParty("a") }, { "supplier", supplier },
                { "chars", CharBuffer.wrap("a") }, { "day", LocalDate.of(2026, 1, 2) }, { "bytes", new byte[] { 1 } },
                { "object", zoned }, { "object", LocalDate.of(2026, 1, 2) }, { "object", new UUID(1, 2) },
                { "object", Color.GREEN }, { "object", DayOfWeek.MONDAY }, { "object", new Secret("a", "p") },
                { "object", Instant.EPOCH }, { "object", new Dto(1L, "a") } });
    }

    @ParameterizedTest
    @MethodSource("valuesPassedAsIs")
    void 標準の型や列挙型もインスタンスならそのまま渡す(String component, Object value) throws ReflectiveOperationException {
        assertThat(throughValues(component, value)).isSameAs(value);
    }

    static Stream<Object[]> valuesConverted() {
        return Stream.of(new Object[][] { { "text", Color.RED, "RED" }, { "text", LocalDate.of(2026, 1, 2), "2026-01-02" },
                { "text", new UUID(1, 2), new UUID(1, 2).toString() },
                { "zoned", OffsetDateTime.parse("2026-01-02T03:04:05+09:00"), ZonedDateTime.parse("2026-01-02T03:04:05+09:00") },
                { "number", new AtomicLong(5), 5L },
                { "number", new BigDecimal("5"), 5L }, { "object", new BigDecimal("1.10"), new BigDecimal("1.10") },
                { "object", 'a', "a" }, { "object", new int[] { 1, 2 }, List.of(1, 2) },
                { "optional", Optional.of(new Dto(1L, "a")), Optional.of(new Dto(1L, "a")) },
                { "optional", Optional.of(Map.of("val", 1)), Optional.of(new Dto(1L, null)) },
                { "optional", new Dto(1L, "a"), Optional.of(new Dto(1L, "a")) },
                { "entry", Map.entry("a", 1), Map.entry("a", 1L) } });
    }

    @ParameterizedTest
    @MethodSource("valuesConverted")
    void 変換先の型のインスタンスでなければ変換する(String component, Object value, Object expected)
            throws ReflectiveOperationException {
        assertThat(throughValues(component, value)).isEqualTo(expected);
    }

    @Test
    void Optionalの中身もそのまま渡す() {
        Dto dto = new Dto(1L, "a");
        assertThat(this.<Values>convert(Map.of("optional", dto), "values").optional()).containsSame(dto);
        assertThat(this.<Values>convert(Map.of("optional", Optional.of(dto)), "values").optional()).containsSame(dto);
        Circle circle = new Circle(1);
        assertThat(this.<PolymorphicHolder>convert(Map.of("optional", circle), "polymorphicHolder").optional())
                .containsSame(circle);
    }

    @JsonIdentityInfo(generator = ObjectIdGenerators.PropertyGenerator.class, property = "id")
    static class Node {

        public int id;
    }

    static class NodesHolder {

        public List<Node> nodes = List.of();

        public Node reference;
    }

    /** 番号による参照は、リテラルで書いたものだけを指せる。そのまま渡したオブジェクトを指すと、null にせずエラーにする。 */
    @Test
    void 番号で参照する型() {
        NodesHolder literal = convert(Map.of("nodes", List.of(Map.of("id", 1)), "reference", 1), "nodesHolder");
        assertThat(literal.reference).isNotNull().isSameAs(literal.nodes.getFirst());
        Node node = new Node();
        node.id = 1;
        NodesHolder holder = convert(Map.of("nodes", List.of(node), "reference", node), "nodesHolder");
        assertThat(holder.reference).isSameAs(node);
        assertThatExceptionOfType(ValueConversionException.class)
                .isThrownBy(() -> convert(Map.of("nodes", List.of(node), "reference", 1), "nodesHolder"));
    }

    static Stream<Object[]> valuesRejected() {
        return Stream.of(new Object[][] { { "text", new Dto(1L, "a") }, { "number", new Dto(1L, "a") },
                { "number", Color.RED }, { "day", ZonedDateTime.parse("2026-01-02T03:04:05+09:00") },
                { "code", new Dto(1L, "a") }, { "day", new Dto(1L, "a") } });
    }

    @ParameterizedTest
    @MethodSource("valuesRejected")
    void 値が変わってしまう変換はエラーになる(String component, Object value) {
        assertThatExceptionOfType(ValueConversionException.class)
                .isThrownBy(() -> throughValues(component, value));
    }

    /** 時差のある日時の文字列は、引数そのものと同じく、項目でも時差を保つ。 */
    @Test
    void 日時の文字列の時差を保つ() {
        Values values = convert(Map.of("offset", "2026-01-02T03:04:05+09:00", "zoned", "2026-01-02T03:04:05+09:00"),
                "values");
        assertThat(values.offset()).isEqualTo(OffsetDateTime.parse("2026-01-02T03:04:05+09:00"));
        assertThat(values.offset()).hasToString("2026-01-02T03:04:05+09:00");
        assertThat(values.zoned()).hasToString("2026-01-02T03:04:05+09:00");
    }

    @Test
    void 項目をまとめて書く型や配列で書く型() {
        Dto dto = new Dto(1L, "a");
        Person person = convert(Map.of("name", "n", "a_city", "c", "a_extra", dto), "person");
        assertThat(person.address.city()).isEqualTo("c");
        assertThat(person.address.extra()).isSameAs(dto);
        List<Pair> pairs = convert(List.of(List.of(dto, dto), new Pair(dto, 1)), "pairList");
        assertThat(pairs.getFirst().first()).isSameAs(dto);
        assertThat(pairs.getFirst().second()).isSameAs(dto);
        assertThat(pairs.get(1)).isEqualTo(new Pair(dto, 1));
    }

    @Test
    void マップのキーと配列() {
        Map<DayOfWeek, Object> keys = Map.of(DayOfWeek.MONDAY, new Built(1));
        assertThat(this.<Map<String, Built>>convert(keys, "builtMap")).isEqualTo(Map.of("MONDAY", new Built(1)));
        Object[] array = { new Built(1), Map.of("x", 2) };
        assertThat(this.<List<Built>>convert(array, "builtList")).containsExactly(new Built(1), new Built(2));
        assertThat(this.<List<Built>>convert(Arrays.asList(new Built(1), null, Map.of("x", 2)), "builtList"))
                .containsExactly(new Built(1), null, new Built(2));
    }
}
