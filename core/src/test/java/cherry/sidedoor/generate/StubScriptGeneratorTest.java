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

package cherry.sidedoor.generate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;
import static org.assertj.core.api.Assertions.catchThrowable;
import static org.mockito.Mockito.mock;

import java.lang.reflect.Method;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.net.URI;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.time.Period;
import java.time.YearMonth;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.Currency;
import java.util.Date;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.Set;
import java.util.UUID;
import java.util.stream.IntStream;
import java.util.stream.Stream;

import org.aspectj.lang.ProceedingJoinPoint;
import org.aspectj.lang.annotation.Around;
import org.aspectj.lang.annotation.Aspect;
import org.assertj.core.api.InstanceOfAssertFactories;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.aop.aspectj.annotation.AspectJProxyFactory;
import org.springframework.context.ApplicationContext;
import org.springframework.util.LinkedCaseInsensitiveMap;
import org.springframework.util.ReflectionUtils;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonProperty;

import cherry.sidedoor.ErrorCode;
import cherry.sidedoor.SidedoorException;
import cherry.sidedoor.record.CallRecord;
import cherry.sidedoor.record.CallRecorder;
import cherry.sidedoor.record.CallRecording;
import cherry.sidedoor.record.CallTarget;
import cherry.sidedoor.record.RequestRecord;
import cherry.sidedoor.record.RequestRecording;
import cherry.sidedoor.record.TestCalls;
import cherry.sidedoor.resolve.ClassResolver;
import cherry.sidedoor.resolve.MethodNotation;
import cherry.sidedoor.script.ScriptEvaluator;
import cherry.sidedoor.script.ValueConverter;
import cherry.sidedoor.stub.StubExecutionException;
import cherry.sidedoor.stub.StubInterception;
import cherry.sidedoor.stub.StubRegistry;
import cherry.sidedoor.value.SecretMask;

/** 記録した呼出しから作ったスクリプト。実際に登録して、同じ結果になることを確かめる。 */
// 項目は写しだけが読む。古い日付の型は、値の例として使う。
@SuppressWarnings({ "UnusedVariable", "JavaUtilDate" })
public class StubScriptGeneratorTest {

    public enum Status {
        ACTIVE, CLOSED
    }

    /** Jackson は、項目に書かれた文字列を、定数の名前ではなく {@code toString()} と照らす。 */
    public enum Rank {
        GOLD {
            @Override
            public String toString() {
                return "金";
            }
        }
    }

    public record Money(BigDecimal amount, Currency currency) {
    }

    public record Paged<T>(List<T> content, long total) {
    }

    public static class Ticket {

        private final byte[] hash;

        private final String owner;

        Ticket(byte[] hash, String owner) {
            this.hash = hash;
            this.owner = owner;
        }

        public byte[] getHash() {
            return hash;
        }

        public String getOwner() {
            return owner;
        }
    }

    public record Holder(Object value) {
    }

    /** よくあるエンティティの形。setter はなく、版の項目には getter もない。 */
    public static class Customer {

        private @Nullable Long id;

        private @Nullable String name;

        private @Nullable LocalDate since;

        private @Nullable Status status;

        private List<Object> orders = new ArrayList<>();

        protected Customer() {
        }

        Customer(@Nullable Long id, @Nullable String name, @Nullable LocalDate since, @Nullable Status status) {
            this.id = id;
            this.name = name;
            this.since = since;
            this.status = status;
        }

        public @Nullable Long getId() {
            return id;
        }

        public @Nullable String getName() {
            return name;
        }

        public @Nullable LocalDate getSince() {
            return since;
        }

        public @Nullable Status getStatus() {
            return status;
        }

        public List<Object> getOrders() {
            return orders;
        }
    }

    public static class Versioned extends Customer {

        private int version;

        @JsonIgnore
        private @Nullable String secret;

        protected Versioned() {
        }

        Versioned(Long id, int version, @Nullable String secret) {
            super(id, "bob", null, null);
            this.version = version;
            this.secret = secret;
        }

        public @Nullable String getSecret() {
            return secret;
        }
    }

    /** 受け取った値をメッセージに入れて断る。 */
    public static class Picky {

        private final String value;

        Picky(String value, boolean unchecked) {
            this.value = value;
        }

        @JsonCreator
        @SuppressWarnings("DoNotCallSuggester") // Jackson が呼ぶ。
        static Picky of(Map<String, Object> values) {
            throw new IllegalArgumentException("断ります: " + values);
        }

        public String getValue() {
            return value;
        }
    }

    /** 結果の種類を型で表す。 */
    public sealed interface Outcome<T> {

        record Done<T>(T value) implements Outcome<T> {
        }

        record NameTaken<T>() implements Outcome<T> {
        }
    }

    /** 記録したときは作れたが、組み立てようとすると、受け取った値をメッセージに入れて断る。 */
    public record Stern(String value) {

        static boolean accepting;

        public Stern {
            if (!accepting) {
                throw new IllegalArgumentException("断ります: " + value);
            }
        }

        static Stern of(String value) {
            accepting = true;
            try {
                return new Stern(value);
            } finally {
                accepting = false;
            }
        }
    }

    /** 組み立てた側にも、写せない項目の初期値がある。 */
    public static class Cart {

        private String owner = "";

        private List<String> items = Collections.unmodifiableList(new ArrayList<>());

        public String getOwner() {
            return owner;
        }
    }

    public record Tags(Set<String> tags) {
    }

    public record Invoiced(Money money) {
    }

    public record Catalog(String name, Map<String, Integer> prices) {

        public Catalog {
            Objects.requireNonNull(prices, "prices は必須です");
        }
    }

    public static class Fragile {

        private final String name;

        @JsonCreator
        public Fragile(@JsonProperty("name") String name) {
            if (name.length() > 3) {
                throw new AssertionError("長い");
            }
            this.name = name;
        }

        Fragile(String name, boolean unchecked) {
            this.name = name;
        }

        public String getName() {
            return name;
        }
    }

    /** 組み立てた回数を数える。 */
    public static class Counted {

        static int count;

        private final String name;

        @JsonCreator
        public Counted(@JsonProperty("name") String name) {
            count++;
            this.name = name;
        }

        public String getName() {
            return name;
        }
    }

    public static class StatusException extends RuntimeException {

        private static final long serialVersionUID = 1L;

        private final @Nullable Integer status;

        public StatusException(String message) {
            super(message);
            this.status = null;
        }

        StatusException(String message, int status) {
            super(message, new IllegalStateException());
            this.status = status;
        }

        @Nullable Integer getStatus() {
            return status;
        }
    }

    /** 状態がないと、メッセージを得るだけで失敗する。 */
    public static class FragileException extends StatusException {

        private static final long serialVersionUID = 1L;

        public FragileException(String message) {
            super(message);
        }

        FragileException(String message, int status) {
            super(message, status);
        }

        @Override
        public String getMessage() {
            return Objects.requireNonNull(getStatus()) + super.getMessage();
        }
    }

    public static class CodeException extends RuntimeException {

        private static final long serialVersionUID = 1L;

        public CodeException(int code) {
            super("code=" + code);
        }
    }

    public static class FixedException extends RuntimeException {

        private static final long serialVersionUID = 1L;

        public FixedException() {
            super("決まった文言");
        }
    }

    /** 記録した文字列がコードとして動けば、呼ばれる。 */
    public static class Trap {

        static boolean sprung;

        public static String spring() {
            sprung = true;
            return "";
        }
    }

    public record Slip(String slipNo, String customerId, int quantity, BigDecimal amount, @Nullable String memo) {
    }

    /** 値を1つだけ包んだ型。 */
    public record Email(String value) {
    }

    public record Invite(Email email, String language) {
    }

    /** 項目は文字列で持ち、取得メソッドは包んだ型を返す、エンティティによくある形。 */
    public static class Invitation {

        private final String email;

        private final long invitedBy;

        private final String state = "PENDING";

        public Invitation(Email email, long invitedBy) {
            this.email = email.value();
            this.invitedBy = invitedBy;
        }

        public Email getEmail() {
            return new Email(email);
        }

        public long getInvitedBy() {
            return invitedBy;
        }

        public String getState() {
            return state;
        }
    }

    /** 相手のアドレスを、スクリプトから読めない。 */
    public static class Notice {

        private final String email;

        private final long invitedBy;

        private final String state = "PENDING";

        private final long serial;

        public Notice(String email, long invitedBy) {
            this.email = email;
            this.invitedBy = invitedBy;
            this.serial = invitedBy + 100;
        }

        public long getInvitedBy() {
            return invitedBy;
        }

        public String getState() {
            return state;
        }

        @Override
        public String toString() {
            return email + serial;
        }
    }

    /** 登録すると、番号が付く。 */
    public static class Registration {

        private @Nullable Long id;

        private final String orderNo;

        private @Nullable Email contact;

        private @Nullable Object lines;

        public Registration(String orderNo) {
            this.orderNo = orderNo;
        }

        public @Nullable Long getId() {
            return id;
        }

        public String getOrderNo() {
            return orderNo;
        }
    }

    public record Mark(char value) {
    }

    public record Count(long value) {
    }

    public record Rate(double value) {
    }

    public record Ratio(Float value) {
    }

    public record Shipment(LocalDateTime shippedAt, ZoneId zone, Date madeAt) {
    }

    /** JavaScript にそのまま書けない名前もある。 */
    public record Named(String 注文番号, int $数量) {
    }

    /** 取得メソッドの名前は、型によって違う。 */
    public static class Payment {

        private final boolean paid;

        private final Boolean closed;

        private final String isbn;

        Payment(boolean paid, Boolean closed, String isbn) {
            this.paid = paid;
            this.closed = closed;
            this.isbn = isbn;
        }

        public boolean isPaid() {
            return paid;
        }

        public Boolean isClosed() {
            return closed;
        }

        public String getIsbn() {
            return isbn;
        }
    }

    /** 公開の項目。 */
    public static class Form {

        public final String code;

        public final Status status;

        public final Object value;

        Form(String code, Status status, Object value) {
            this.code = code;
            this.status = status;
            this.value = value;
        }
    }

    /** 識別子の型が、継承した側で決まる。 */
    public abstract static class Identified<T> {

        private final T id;

        Identified(T id) {
            this.id = id;
        }

        public T getId() {
            return id;
        }
    }

    public static class Invoice extends Identified<Long> {

        private final String title;

        Invoice(Long id, String title) {
            super(id);
            this.title = title;
        }

        public String getTitle() {
            return title;
        }
    }

    /** 公開されていない親のメソッドも、公開された子のものとして呼べる。 */
    static class Hidden {

        public final int number;

        private final String code;

        Hidden(String code, int number) {
            this.code = code;
            this.number = number;
        }

        public String getCode() {
            return code;
        }
    }

    public static class Visible extends Hidden {

        Visible(String code, int number) {
            super(code, number);
        }
    }

    static class Enclosing {

        public record Inner(String code) {
        }
    }

    /** どの項目も、値と同じ型を返す公開の取得メソッドがない。 */
    public static class Closed {

        private final String text = "a";

        private final int number = 1;

        private final String secret = "b";

        private final String shared = "c";

        private final String keyed = "d";

        private final String flag = "e";

        private final String silent = "f";

        public Object getText() {
            return text;
        }

        public long getNumber() {
            return number;
        }

        String getSecret() {
            return secret;
        }

        public static String getShared() {
            return "c";
        }

        public String getKeyed(String key) {
            return keyed + key;
        }

        public String isFlag() {
            return flag;
        }
    }

    /** 取得メソッドがどちらの項目を返すのか分からない。 */
    public static class Shadowing extends Invoice {

        private final String title = "子";

        Shadowing() {
            super(1L, "親");
        }
    }

    /** 公開されていないクラスでも、公開された親の取得メソッドは呼べる。 */
    static class Draft extends Invoice {

        Draft(Long id, String title) {
            super(id, title);
        }
    }

    interface Event {
    }

    public record Placed(String orderNo) implements Event {
    }

    public record Shipped(String orderNo) implements Event {
    }

    public record Rope(int length) {
    }

    /** ほかのクラスと同じ名前の、引数のあるメソッド。 */
    public static class Numbered implements Event {

        public String orderNo(int branch) {
            return "A1-" + branch;
        }

        public String status(int code) {
            return "S" + code;
        }
    }

    interface Store<T> {

        String save(@Nullable T value);
    }

    interface SlipStore extends Store<Slip> {
    }

    static class SlipStoreImpl implements SlipStore {

        @Override
        public String save(@Nullable Slip value) {
            return "元の処理: " + value;
        }
    }

    /** 項目が多く、どれも別の値。 */
    public record Wide(int a, int b, int c, int d, int e, int f, int g, int h, int i, int j, int k, int l) {

        static Wide from(int first) {
            return new Wide(first, first + 1, first + 2, first + 3, first + 4, first + 5, first + 6, first + 7,
                    first + 8, first + 9, first + 10, first + 11);
        }
    }

    interface Finder<T> {

        Optional<T> find(String key);
    }

    interface CustomerFinder extends Finder<Customer> {
    }

    /** 戻り値の型の例。スタブが効かなければ、どれも失敗する。 */
    @SuppressWarnings("unused") // 名前で探して呼ぶ。
    static class Samples implements Finder<Customer> {

        @SuppressWarnings("TypeParameterUnusedInFormals") // どの戻り値の型でも使えるようにする。
        private static <T> T original() {
            throw new AssertionError("元の処理が動きました");
        }

        int intValue() { return original(); }

        Long longValue() { return original(); }

        char charValue() { return original(); }

        boolean booleanValue() { return original(); }

        double doubleValue() { return original(); }

        Float floatValue() { return original(); }

        String string() { return original(); }

        BigDecimal decimal() { return original(); }

        BigInteger integer() { return original(); }

        Object object() { return original(); }

        LocalDate localDate() { return original(); }

        LocalTime localTime() { return original(); }

        LocalDateTime localDateTime() { return original(); }

        OffsetDateTime offsetDateTime() { return original(); }

        ZonedDateTime zonedDateTime() { return original(); }

        Instant instant() { return original(); }

        YearMonth yearMonth() { return original(); }

        Duration duration() { return original(); }

        Period period() { return original(); }

        ZoneId zone() { return original(); }

        Date date() { return original(); }

        Timestamp timestamp() { return original(); }

        java.sql.Date sqlDate() { return original(); }

        java.sql.Time sqlTime() { return original(); }

        UUID uuid() { return original(); }

        URI uri() { return original(); }

        Locale locale() { return original(); }

        Currency currency() { return original(); }

        Status status() { return original(); }

        Rank rank() { return original(); }

        Optional<String> optional() { return original(); }

        OptionalInt optionalInt() { return original(); }

        List<Long> longs() { return original(); }

        Set<String> strings() { return original(); }

        int[] ints() { return original(); }

        byte[] bytes() { return original(); }

        String[][] arrays() { return original(); }

        Map<String, Integer> counts() { return original(); }

        Map<Long, Status> statuses() { return original(); }

        Stern stern() { return original(); }

        List<Catalog> catalogs() { return original(); }

        Outcome<Customer> outcome() { return original(); }

        Money money() { return original(); }

        Customer customer() { return original(); }

        Versioned versioned() { return original(); }

        Picky picky() { return original(); }

        List<Customer> customers() { return original(); }

        Paged<Customer> page() { return original(); }

        Holder holder() { return original(); }

        Collection<String> collection() { return original(); }

        Tags tags() { return original(); }

        Optional<Cart> cart() { return original(); }

        Fragile fragile() { return original(); }

        Comparable<?> comparable() { return original(); }

        void nothing() { original(); }

        @Override
        public Optional<Customer> find(String key) { return original(); }

        String lookup(@Nullable Object key, String other) { return "元の処理: " + key; }

        Map<String, Object> row() { return original(); }

        String lookupLong(long key) { return "元の処理: " + key; }

        String describe(@Nullable Object value) { return "元の処理: " + value; }

        String publish(@Nullable Event event) { return "元の処理: " + event; }

        String bill(@Nullable Invoice invoice) { return "元の処理: " + invoice; }

        String enter(@Nullable Slip slip) { return "元の処理: " + slip; }

        String enterAs(@Nullable Slip slip, String key) { return "元の処理: " + slip; }

        String total(@Nullable Wide wide) { return "元の処理: " + wide; }

        String link(@Nullable Object left, @Nullable Object right) { return "元の処理: " + left + ", " + right; }

        void accept(String key) { throw new IllegalStateException("元の処理: " + key); }

        Counted counted(String key) { return original(); }
    }

    @Aspect
    static class StubAspect {

        private final StubInterception stubs;

        StubAspect(StubInterception stubs) {
            this.stubs = stubs;
        }

        @Around("execution(* cherry.sidedoor.generate.StubScriptGeneratorTest.*.*(..))")
        public Object around(ProceedingJoinPoint pjp) throws Throwable {
            return stubs.around(pjp);
        }
    }

    private final ClassResolver classResolver = new ClassResolver(getClass().getClassLoader());

    private final ScriptEvaluator scriptEvaluator = new ScriptEvaluator(mock(ApplicationContext.class),
            getClass().getClassLoader());

    private final ValueConverter valueConverter = new ValueConverter(getClass().getClassLoader());

    private final StubRegistry registry = new StubRegistry(classResolver, scriptEvaluator);

    private final StubScriptGenerator generator = new StubScriptGenerator(classResolver, scriptEvaluator,
            valueConverter);

    private final Samples samples = samples();

    private CallRecorder recorder = new CallRecorder(new SecretMask(List.of()));

    private RequestRecording recording = recorder.start("GET /");

    private Samples samples() {
        AspectJProxyFactory factory = new AspectJProxyFactory(new Samples());
        factory.setProxyTargetClass(true);
        factory.addAspect(new StubAspect(new StubInterception(registry, scriptEvaluator, valueConverter)));
        return factory.getProxy();
    }

    @BeforeEach
    void setTrap() {
        Trap.sprung = false;
    }

    private static Method method(String name) {
        return Stream.of(Samples.class.getDeclaredMethods()).filter(each -> each.getName().equals(name))
                .filter(each -> !each.isBridge()).findFirst().orElseThrow();
    }

    private CallRecording start(String name, @Nullable Object... arguments) {
        return TestCalls.start(recording, method(name), arguments);
    }

    /**
     * 作ったもののうち、登録して確かめる形。条件を付けられれば、その形とする。
     *
     * @param name 条件を付けられなければ空文字
     * @param unconditional 条件を付けたときの、引数によらない形。付けられなければ、登録する形がそれなので null
     */
    private record Made(String className, String method, String name, String script, List<String> notes,
            StubScript.@Nullable Form unconditional) {

        static Made of(StubScript made) {
            StubScript.Conditional conditional = made.conditional();
            StubScript.Form form = conditional == null ? made.unconditional() : conditional.form();
            return new Made(made.className(), made.method(), conditional == null ? "" : conditional.name(), form.script(),
                    form.notes(), conditional == null ? null : made.unconditional());
        }

        boolean conditional() {
            return unconditional != null;
        }
    }

    /** ここまでに記録した呼出しの1つから、スクリプトを作って登録する。 */
    private Made generate(int call) {
        return generate(call, null);
    }

    private Made generate(int call, @Nullable CallRecord counterpart) {
        RequestRecord record = finish();
        Made script = Made.of(generator.generate(record, record.calls().get(call), counterpart));
        registry.register(script.className(), script.method(), script.script());
        return script;
    }

    /** ここまでの記録を終え、次の記録を始める。 */
    private RequestRecord finish() {
        recorder.finish(recording, 200);
        recording = recorder.start("GET /");
        return recorder.records().getFirst();
    }

    /** 比べる相手の呼出しを、別のリクエストとして記録する。記録の途中では使わない。 */
    private CallRecord counterpart(String name, @Nullable Object... arguments) {
        start(name, arguments).returned("相手");
        return finish().calls().getFirst();
    }

    private void registerUnconditional(Made script) {
        assertThat(script.conditional()).isTrue();
        assertThat(script.unconditional()).isNotNull();
        registry.register(script.className(), script.method(), script.unconditional().script());
    }

    private Made generate(String method, @Nullable Object value) {
        start(method).returned(value);
        return generate(0);
    }

    private @Nullable Object invoke(String name, @Nullable Object... arguments) {
        Method method = method(name);
        ReflectionUtils.makeAccessible(method);
        return ReflectionUtils.invokeMethod(method, samples, arguments);
    }

    /** 先頭のコメントを除いたもの。 */
    private static String body(Made script) {
        return script.script().lines().filter(line -> !line.startsWith("//")).reduce((a, b) -> a + "\n" + b)
                .orElseThrow();
    }

    /** 題と注意を除いた、ただのコメント。 */
    private static List<String> comments(Made script) {
        return script.script().lines().skip(1).filter(line -> line.startsWith("// ") && !line.startsWith("// 注意: "))
                .toList();
    }

    static Customer bob() {
        return new Customer(1L, "bob", LocalDate.of(2026, 1, 2), Status.ACTIVE);
    }

    static Stream<Arguments> values() {
        Map<String, Integer> counts = new LinkedHashMap<>();
        counts.put("a", 1);
        counts.put("b-c", null);
        counts.put("__proto__", 3);
        Map<String, Integer> numbered = new LinkedHashMap<>();
        numbered.put("b", 1);
        numbered.put("10", 2);
        numbered.put("9", 3);
        return Stream.of(
                Arguments.of("intValue", -42, "-42"),
                Arguments.of("longValue", (1L << 53) - 1, "9007199254740991"),
                Arguments.of("longValue", (1L << 53) + 1, "9007199254740993n"),
                Arguments.of("longValue", Long.MIN_VALUE, "-9223372036854775808n"),
                Arguments.of("longValue", null, "null"),
                Arguments.of("charValue", '"', "\"\\\"\""),
                Arguments.of("booleanValue", false, "false"),
                Arguments.of("doubleValue", 1.0, "1.0"),
                Arguments.of("doubleValue", 1.0E300, "1.0E300"),
                Arguments.of("doubleValue", -0.0, "-0.0"),
                Arguments.of("doubleValue", Double.NaN, "NaN"),
                Arguments.of("doubleValue", Double.NEGATIVE_INFINITY, "-Infinity"),
                Arguments.of("floatValue", 0.1f, "0.1"),
                Arguments.of("string", "", "\"\""),
                Arguments.of("decimal", new BigDecimal("12.50"), "\"12.50\""),
                Arguments.of("decimal", new BigDecimal("1E+3"), "\"1E+3\""),
                Arguments.of("object", new BigDecimal("12.50"),
                        "new (Java.type(\"java.math.BigDecimal\"))(\"12.50\")"),
                Arguments.of("integer", new BigInteger("123456789012345678901234567890"),
                        "123456789012345678901234567890n"),
                Arguments.of("localDate", LocalDate.of(2026, 1, 2), "\"2026-01-02\""),
                Arguments.of("object", LocalDate.of(2026, 1, 2),
                        "Java.type(\"java.time.LocalDate\").parse(\"2026-01-02\")"),
                Arguments.of("localTime", LocalTime.of(1, 2), "\"01:02\""),
                Arguments.of("localDateTime", LocalDateTime.of(2026, 1, 2, 3, 4, 5, 6),
                        "\"2026-01-02T03:04:05.000000006\""),
                Arguments.of("offsetDateTime", OffsetDateTime.parse("2026-01-02T03:04:05.000000006+05:30"),
                        "\"2026-01-02T03:04:05.000000006+05:30\""),
                Arguments.of("zonedDateTime", ZonedDateTime.parse("2026-01-02T03:04:05+09:00[Asia/Tokyo]"),
                        "\"2026-01-02T03:04:05+09:00[Asia/Tokyo]\""),
                Arguments.of("instant", Instant.parse("2026-01-02T03:04:05.000000006Z"),
                        "\"2026-01-02T03:04:05.000000006Z\""),
                Arguments.of("yearMonth", YearMonth.of(2026, 1), "\"2026-01\""),
                Arguments.of("duration", Duration.ofMillis(1500), "\"PT1.5S\""),
                Arguments.of("period", Period.ofDays(3), "\"P3D\""),
                Arguments.of("zone", ZoneId.of("Asia/Tokyo"), "\"Asia/Tokyo\""),
                Arguments.of("date", new Date(1), "Java.type(\"java.util.Date\").from("
                        + "Java.type(\"java.time.Instant\").parse(\"1970-01-01T00:00:00.001Z\"))"),
                Arguments.of("timestamp", Timestamp.from(Instant.parse("2026-01-02T03:04:05.000000006Z")),
                        "Java.type(\"java.sql.Timestamp\").from("
                                + "Java.type(\"java.time.Instant\").parse(\"2026-01-02T03:04:05.000000006Z\"))"),
                Arguments.of("sqlDate", java.sql.Date.valueOf("2026-01-02"),
                        "Java.type(\"java.sql.Date\").valueOf(\"2026-01-02\")"),
                Arguments.of("sqlDate", new java.sql.Date(1_700_000_012_345L),
                        "new (Java.type(\"java.sql.Date\"))(1700000012345)"),
                Arguments.of("sqlTime", java.sql.Time.valueOf("01:02:03"),
                        "Java.type(\"java.sql.Time\").valueOf(\"01:02:03\")"),
                Arguments.of("uuid", new UUID(1, 2), "\"00000000-0000-0001-0000-000000000002\""),
                Arguments.of("uri", URI.create("http://a.b/?c=d"), "\"http://a.b/?c=d\""),
                Arguments.of("locale", Locale.JAPAN, "\"ja-JP\""),
                Arguments.of("currency", Currency.getInstance("JPY"), "\"JPY\""),
                Arguments.of("status", Status.ACTIVE, "\"ACTIVE\""),
                Arguments.of("rank", Rank.GOLD, "\"GOLD\""),
                Arguments.of("comparable", Status.ACTIVE,
                        "Java.type(\"" + Status.class.getName() + "\").ACTIVE"),
                Arguments.of("optional", Optional.empty(), "null"),
                Arguments.of("optional", Optional.of("a"), "\"a\""),
                Arguments.of("optionalInt", OptionalInt.of(3), "3"),
                Arguments.of("optionalInt", OptionalInt.empty(), "null"),
                Arguments.of("longs", new ArrayList<>(Arrays.asList(1L, null)), "[1, null]"),
                Arguments.of("longs", List.of(), "[]"),
                Arguments.of("strings", new LinkedHashSet<>(List.of("b", "a")), "[\"b\", \"a\"]"),
                Arguments.of("collection", new ArrayList<>(List.of("a")), "[\"a\"]"),
                Arguments.of("tags", new Tags(new HashSet<>(Set.of("a", "b"))), "({tags: [\"a\", \"b\"]})"),
                Arguments.of("ints", new int[] { 1, 2 }, "[1, 2]"),
                Arguments.of("bytes", new byte[] { 1, -2 }, "\"Af4=\""),
                Arguments.of("bytes", new byte[0], "[]"),
                Arguments.of("holder", new Holder(new byte[] { 1, -2 }),
                        "({value: Java.type(\"java.util.Base64\").getDecoder().decode(\"Af4=\")})"),
                Arguments.of("holder", new Holder(new byte[0]),
                        "({value: Java.type(\"java.util.Base64\").getDecoder().decode(\"\")})"),
                Arguments.of("arrays", new String[][] { { "a" }, {} }, "[[\"a\"], []]"),
                Arguments.of("counts", counts, "({a: 1, \"b-c\": null, [\"__proto__\"]: 3})"),
                Arguments.of("counts", numbered, "new Map([[\"b\", 1], [\"10\", 2], [\"9\", 3]])"),
                Arguments.of("statuses", Map.of(1L, Status.CLOSED), "new Map([[1, \"CLOSED\"]])"),
                Arguments.of("money", new Money(new BigDecimal("1.0"), Currency.getInstance("JPY")),
                        "({amount: \"1.0\", currency: \"JPY\"})"),
                Arguments.of("holder", new Holder(new BigDecimal("1.0")),
                        "({value: new (Java.type(\"java.math.BigDecimal\"))(\"1.0\")})"),
                Arguments.of("holder", new Holder(Rank.GOLD),
                        "({value: Java.type(\"" + Rank.class.getName() + "\").GOLD})"),
                Arguments.of("customer", bob(),
                        "({id: 1, name: \"bob\", since: \"2026-01-02\", status: \"ACTIVE\", orders: []})"),
                Arguments.of("find", Optional.of(new Customer(null, null, null, null)),
                        "({id: null, name: null, since: null, status: null, orders: []})"),
                Arguments.of("page", new Paged<>(List.of(bob()), 1), """
                        ({
                          content: [{id: 1, name: "bob", since: "2026-01-02", status: "ACTIVE", orders: []}],
                          total: 1
                        })"""));
    }

    @ParameterizedTest
    @MethodSource("values")
    void 作ったスクリプトを登録すると同じ値が返る(String method, @Nullable Object value, String expected) {
        Made script = generate(method, value);
        assertThat(body(script)).isEqualTo(expected);
        assertThat(script.notes()).isEmpty();
        assertThat(script.script()).startsWith(
                "// 記録 #1 の %s と同じ結果にする\n".formatted(MethodNotation.shortened(method(method))));
        Object[] arguments = method.equals("find") ? new Object[] { "any" } : new Object[0];
        assertThat(invoke(method, arguments)).usingRecursiveComparison()
                .withEqualsForType(Double::equals, Double.class).withEqualsForType(Float::equals, Float.class)
                .isEqualTo(value);
    }

    @Test
    void 戻り値のないメソッドは元の処理を行わない() {
        assertThat(body(generate("nothing", null))).isEqualTo("undefined");
        invoke("nothing");
    }

    @Test
    void 組み立てられない部分は除いて値を書かずに注意を示す() {
        Versioned versioned = new Versioned(1L, 7, "秘密の値");
        versioned.getOrders().add(Stream.of(1));
        Made script = generate("versioned", versioned);
        assertThat(script.notes()).containsExactly("orders は含めていません(Head)");
        assertThat(script.script().lines().filter(line -> line.startsWith("// 注意: "))
                .map(line -> line.substring("// 注意: ".length()))).containsExactlyElementsOf(script.notes());
        assertThat(invoke("versioned")).isInstanceOfSatisfying(Versioned.class,
                made -> assertThat(made.getName()).isEqualTo("bob"));

        assertThat(generate("customers", IntStream.range(0, 3).mapToObj(i -> {
            Customer customer = bob();
            customer.getOrders().add(Stream.of(i));
            return customer;
        }).toList()).notes()).containsExactly("[].orders は含めていません(Head)");
    }

    @Test
    void 写せない項目を注意に示す() {
        Cart cart = new Cart();
        cart.items = Collections.unmodifiableList(List.of("りんご"));
        assertThat(generate("cart", Optional.of(cart)).notes())
                .containsExactly("items は含めていません(UnmodifiableRandomAccessList)");
        assertThat(generate("strings", new LinkedHashSet<>(List.of("b", "a"))).notes()).isEmpty();
        assertThat(generate("collection", new HashMap<>(Map.of(1, "a")).values()).notes()).isEmpty();
    }

    /** 記録で値を隠す、既定の設定にする。 */
    private void maskSecrets() {
        recorder = new CallRecorder();
        recording = recorder.start("GET /");
    }

    /** 隠した項目の分だけ、どの作り方にも注意が付く。それでも、型の違わない作り方を選ぶ。 */
    @ParameterizedTest
    @ValueSource(strings = { "customer", "versioned", "object" })
    void 隠した項目は除いて同じ型の値を作り理由を示す(String method) {
        maskSecrets();
        Made script = generate(method, new Versioned(1L, 7, "秘密の値"));
        assertThat(script.notes()).containsExactly(
                "secret は含めていません(秘密の値なので隠しました。対象アプリの sidedoor.recording.mask で変えられます)");
        assertThat(script.script()).doesNotContain("秘密の値\"");
        assertThat(invoke(method)).isInstanceOfSatisfying(Versioned.class, made -> {
            assertThat(made.getName()).isEqualTo("bob");
            assertThat(made.getSecret()).isNull();
        });
    }

    @Test
    void 隠した引数は条件に含めない() {
        maskSecrets();
        start("find", "{noop}a").returned(bob());
        assertThat(generate(0).script()).doesNotContain("{noop}")
                .contains("// arg0 は、隠した値なので、条件に含めていません\n");
        start("find", new Versioned(1L, 7, "秘密の値")).returned(bob());
        assertThat(generate(0).script()).contains("arg0?.getId?.() === 1").doesNotContain("秘密の値", "ecret");
    }

    @Test
    void 結果そのものを隠したときは作れない理由に設定の名前を示す() {
        maskSecrets();
        start("string").returned("{noop}a");
        assertThatExceptionOfType(SidedoorException.class).isThrownBy(() -> generate(0)).satisfies(e -> {
            assertThat(e.code()).isEqualTo(ErrorCode.SCRIPT_UNAVAILABLE);
            assertThat(e).hasMessageContaining("sidedoor.recording.mask");
        });
    }

    /** 何も注意せずに違う型の値を返すことのないようにする。 */
    @Test
    void 宣言の型からは分からない型は違うことを示す() {
        assertThat(generate("object", 1L).notes()).containsExactly("戻り値 の型が違います(Long → Integer)");
        assertThat(generate("object", Set.of(1)).notes()).containsExactly("戻り値 の型が違います(Set → List)");
    }

    @Test
    void 変換できなければスクリプトは返して理由を示す() {
        Made script = generate("stern", Stern.of("a\u2028b\nTrap"));
        assertThat(body(script)).isEqualTo("({value: \"a\\u2028b\\nTrap\"})");
        assertThat(script.notes()).singleElement().asString().startsWith("このままでは戻り値にできません: ")
                .contains("a b Trap");
    }

    /** 必須の項目を写せないと作れない。理由は、変換のエラーのメッセージからは分からない。 */
    @Test
    void 変換できなければ写せなかった項目も示す() {
        Catalog catalog = new Catalog("a", Collections.unmodifiableMap(new HashMap<>(Map.of("b", 1))));
        assertThat(generate("catalogs", List.of(catalog)).notes()).hasSize(2)
                .satisfies(notes -> assertThat(notes.getFirst()).startsWith("このままでは戻り値にできません: "))
                .element(1).isEqualTo("[].prices は含めていません(UnmodifiableMap)");
    }

    static Stream<Arguments> 項目へ直に入れて作る値() {
        String prefix = "make(\"" + StubScriptGeneratorTest.class.getName() + "$";
        Versioned versioned = new Versioned(1L, 7, "秘密の値");
        return Stream.of(
                // 宣言の型からは、どのクラスか分からない。
                Arguments.of("outcome", new Outcome.NameTaken<Customer>(), prefix + "Outcome$NameTaken\", {})"),
                Arguments.of("customer", versioned, null), Arguments.of("object", new Money(BigDecimal.TEN,
                        Currency.getInstance("JPY")), prefix + "Money\", {amount: \"10\", currency: \"JPY\"})"),
                Arguments.of("object", new ArrayList<>(List.of(new Tags(Set.of("a")))), "[" + prefix + "Tags\", {tags: [\"a\"]})]"),
                // コンストラクタや設定できる項目からは作れない。
                Arguments.of("versioned", versioned, null),
                Arguments.of("picky", new Picky("a", true), prefix + "Picky\", {value: \"a\"})"),
                Arguments.of("fragile", new Fragile("long", true), prefix + "Fragile\", {name: \"long\"})"));
    }

    @ParameterizedTest
    @MethodSource("項目へ直に入れて作る値")
    void ほかの方法で作れなければ項目へ直に入れて作る(String method, Object value, @Nullable String expected) {
        Made script = generate(method, value);
        assertThat(script.notes()).isEmpty();
        if (expected != null) {
            assertThat(body(script)).isEqualTo(expected);
        }
        assertThat(script.script()).contains("make(");
        assertThat(invoke(method)).hasSameClassAs(value).usingRecursiveComparison().isEqualTo(value);
    }

    /** 中の型が宣言から分かるところは、簡潔なままにする。 */
    @Test
    void 項目へ直に入れて作るクラスは必要なものだけにする() {
        Outcome<Customer> done = new Outcome.Done<>(bob());
        Made script = generate("outcome", done);
        assertThat(script.notes()).isEmpty();
        // Done の項目の型は T なので、中の Customer も指定が要る。
        assertThat(body(script).split("make\\(")).hasSize(3);
        assertThat(invoke("outcome")).usingRecursiveComparison().isEqualTo(done);

        Invoiced invoiced = new Invoiced(new Money(BigDecimal.TEN, Currency.getInstance("JPY")));
        script = generate("object", invoiced);
        assertThat(script.notes()).isEmpty();
        assertThat(body(script)).endsWith("$Invoiced\", {money: {amount: \"10\", currency: \"JPY\"}})").containsOnlyOnce("make(");
        assertThat(invoke("object")).isEqualTo(invoiced);
    }

    @Test
    void 写せない結果からは作れない() {
        start("object").returned(Stream.of(1));
        assertThatExceptionOfType(SidedoorException.class).isThrownBy(() -> generate(0)).satisfies(e -> {
            assertThat(e.code()).isEqualTo(ErrorCode.SCRIPT_UNAVAILABLE);
            assertThat(e).hasMessageEndingWith("作れません: Head");
        });
    }

    static Stream<Arguments> exceptions() {
        String prefix = "throw new (Java.type(\"";
        return Stream.of(
                Arguments.of(new IllegalStateException("だめ\n\"です\""),
                        prefix + "java.lang.IllegalStateException\"))(\"だめ\\n\\\"です\\\"\")", null),
                Arguments.of(new IllegalStateException(), prefix + "java.lang.IllegalStateException\"))()", null),
                Arguments.of(new NullPointerException("空"), prefix + "java.lang.NullPointerException\"))(\"空\")", null),
                Arguments.of(new FixedException(), prefix + FixedException.class.getName() + "\"))()", null),
                Arguments.of(new IllegalStateException("長".repeat(1001)),
                        prefix + "java.lang.IllegalStateException\"))(\"" + "長".repeat(1000) + "…\")",
                        "例外のメッセージが違います"),
                Arguments.of(new CodeException(3), prefix + CodeException.class.getName() + "\"))(\"code=3\")",
                        "このままでは同じ例外を投げられません: "));
    }

    @ParameterizedTest
    @MethodSource("exceptions")
    void 例外を投げた呼出しは同じ例外を投げる(RuntimeException thrown, String expected, @Nullable String note) {
        start("string").threw(thrown);
        Made script = generate(0);
        assertThat(body(script)).isEqualTo(expected);
        if (note != null) {
            assertThat(script.notes()).singleElement().asString().startsWith(note);
            return;
        }
        assertThat(script.notes()).isEmpty();
        assertThat(catchThrowable(() -> invoke("string"))).hasSameClassAs(thrown).hasMessage(thrown.getMessage());
    }

    @Test
    void 例外のメッセージのほかの内容が違えば注意を示す() {
        start("string").threw(new SQLException("だめ", "23505", 1062));
        assertThat(generate(0).notes()).containsExactly("例外の SQLState の型が違います(String → null)",
                "例外の errorCode の値が違います");
        start("string").threw(new StatusException("だめ", 409));
        assertThat(generate(0).notes()).containsExactly("例外の status の型が違います(Integer → null)",
                "例外の cause の型が違います(IllegalStateException → null)");
        start("string").threw(new FragileException("だめ", 409));
        assertThat(generate(0).notes()).singleElement().asString().startsWith("このままでは同じ例外を投げられません: ");
    }

    private static final String TRAP = "Java.type(\"" + Trap.class.getName() + "\").spring()";

    @ParameterizedTest
    @ValueSource(strings = { "\" + TRAP + \"", "\\\" + TRAP + \\\"", "\n;TRAP//", "\r;TRAP//", "\u2028;TRAP//",
            "\u2029;TRAP//", "*/TRAP/*", "${TRAP}", "`${TRAP}`", "' + TRAP + '", "</script><script>TRAP</script>",
            "\u202e;TRAP", "\\", "\0\ud800x\udc00", "😀__proto__" })
    void 記録した文字列はコードとして動かない(String template) {
        String attack = template.replace("TRAP", TRAP);
        assertThat(generate("string", attack).notes()).isEmpty();
        assertThat(invoke("string")).isEqualTo(attack);
        assertThat(generate("counts", Map.of(attack, 1)).notes()).isEmpty();
        assertThat(invoke("counts")).isEqualTo(Map.of(attack, 1));
        assertThat(generate("holder", new Holder(List.of(new BigDecimal("1.0"), attack))).notes()).isEmpty();
        assertThat(invoke("holder")).isEqualTo(new Holder(List.of(new BigDecimal("1.0"), attack)));

        // 注意のコメントには、変換のエラーのメッセージを通して値が入りうる。
        assertThat(generate("stern", Stern.of(attack)).notes()).hasSize(1);
        assertThat(catchThrowable(() -> invoke("stern"))).isInstanceOf(StubExecutionException.class);
        assertThat(generate("picky", new Picky(attack, true)).notes()).isEmpty();
        assertThat(invoke("picky")).usingRecursiveComparison().isEqualTo(new Picky(attack, true));

        start("string").threw(new IllegalStateException(attack));
        generate(0);
        assertThat(catchThrowable(() -> invoke("string"))).isInstanceOf(IllegalStateException.class)
                .hasMessage(attack);

        start("lookup", attack, "").returned("a");
        start("lookup", "b", "").returned(attack);
        generate(0);
        assertThat(invoke("lookup", attack, "")).isEqualTo("a");
        assertThat(invoke("lookup", "b", "")).isEqualTo(attack);

        start("describe", new Invoice(1L, attack)).returned("a");
        generate(0);
        assertThat(invoke("describe", new Invoice(1L, attack))).isEqualTo("a");
        assertThat(Trap.sprung).isFalse();
    }

    /** 上のテストが、動いたことを見落とさないことを確かめる。 */
    @Test
    void 罠はスクリプトから呼べる() {
        registry.register(Samples.class.getName(), "string", TRAP);
        invoke("string");
        assertThat(Trap.sprung).isTrue();
    }

    static Stream<Arguments> pairs() {
        return Stream.of(
                Arguments.of(1, 2),
                Arguments.of(1L << 53, (1L << 53) + 1),
                Arguments.of("a", "b"),
                Arguments.of("", null),
                Arguments.of("1", 1),
                Arguments.of(new BigDecimal("1.50"), new BigDecimal("1.51")),
                Arguments.of(LocalDate.of(2026, 1, 2), LocalDate.of(2026, 1, 3)),
                Arguments.of(LocalDateTime.of(2026, 1, 2, 3, 4), LocalDateTime.of(2026, 1, 2, 3, 5)),
                Arguments.of(new Date(1), new Date(2)),
                Arguments.of(Status.ACTIVE, Status.CLOSED),
                Arguments.of(null, "null"));
    }

    @ParameterizedTest
    @MethodSource("pairs")
    void 記録と同じ引数のときだけ結果を返しほかの引数では元の処理を行う(@Nullable Object key, @Nullable Object other) {
        start("lookup", key, "x").returned("記録");
        Made script = generate(0);
        assertThat(script.conditional()).isTrue();
        assertThat(script.notes()).isEmpty();
        assertThat(comments(script)).isEmpty();
        assertThat(invoke("lookup", key, "x")).isEqualTo("記録");
        assertThat(invoke("lookup", other, "x")).isEqualTo("元の処理: " + other);
        assertThat(invoke("lookup", key, "y")).isEqualTo("元の処理: " + key);

        registerUnconditional(script);
        assertThat(invoke("lookup", other, "y")).isEqualTo("記録");
    }

    @Test
    void 引数によらずいつも返す形も添える() {
        String name = "長い名前".repeat(10);
        Customer customer = new Customer(1L, name, LocalDate.of(2026, 1, 2), Status.ACTIVE);
        customer.getOrders().add(Stream.of(1));
        start("find", "a").returned(Optional.of(customer));
        Made script = generate(0);
        String note = "orders は含めていません(Head)";
        String title = "// 記録 #1 の find(String) と同じ結果にする\n// 注意: " + note + "\n";
        assertThat(script.notes()).containsExactly(note);
        assertThat(script.script()).isEqualTo(title + """
                const recorded = () => {
                  if (arg0 === "a") return {
                    id: 1,
                    name: "%s",
                    since: "2026-01-02",
                    status: "ACTIVE"
                  }
                  return proceed()  // 記録にない引数では、次のスタブか元の処理へ進む
                }
                recorded()""".formatted(name));
        assertThat(script.unconditional()).isEqualTo(new StubScript.Form(title + """
                ({
                  id: 1,
                  name: "%s",
                  since: "2026-01-02",
                  status: "ACTIVE"
                })""".formatted(name), List.of(note)));

        assertThat(invoke("find", "a")).asInstanceOf(InstanceOfAssertFactories.OPTIONAL)
                .get().extracting("name").isEqualTo(name);
        assertThat(catchThrowable(() -> invoke("find", "b"))).hasMessage("元の処理が動きました");
        registerUnconditional(script);
        assertThat(invoke("find", "b")).asInstanceOf(InstanceOfAssertFactories.OPTIONAL).isPresent();
    }

    @Test
    void 戻り値がなくても例外でも記録と同じ引数のときだけ同じ結果にする() {
        start("accept", "a").returned(null);
        assertThat(body(generate(0))).contains("  if (arg0 === \"a\") return undefined\n");
        invoke("accept", "a");
        assertThat(catchThrowable(() -> invoke("accept", "b"))).hasMessage("元の処理: b");

        start("lookup", "a", "x").threw(new IllegalArgumentException("だめ"));
        generate(0);
        assertThat(catchThrowable(() -> invoke("lookup", "a", "x"))).isInstanceOf(IllegalArgumentException.class)
                .hasMessage("だめ");
        assertThat(invoke("lookup", "b", "x")).isEqualTo("元の処理: b");
    }

    @Test
    void 写せない引数は条件に含めず条件にできる引数がなければいつも返す() {
        start("lookup", List.of(1), "x").returned("1");
        Made script = generate(0);
        assertThat(script.conditional()).isTrue();
        assertThat(script.notes()).isEmpty();
        assertThat(comments(script)).containsExactly("// arg0 は、写せない値なので、条件に含めていません");
        assertThat(invoke("lookup", List.of(2), "x")).isEqualTo("1");
        assertThat(invoke("lookup", List.of(1), "y")).isEqualTo("元の処理: [1]");

        start("describe", List.of(1)).returned("1");
        script = generate(0);
        assertThat(script.conditional()).isFalse();
        assertThat(script.unconditional()).isNull();
        assertThat(script.notes()).isEmpty();
        assertThat(script.script()).endsWith("""
                 と同じ結果にする
                // arg0 は、写せない値なので、条件に含めていません
                // 条件にできる引数がないので、引数によらず、いつもこの結果を返します
                "1\"""");
        assertThat(invoke("describe", List.of(2))).isEqualTo("1");

        script = generate("string", "a");
        assertThat(script.conditional()).isFalse();
        assertThat(script.unconditional()).isNull();
        assertThat(comments(script)).isEmpty();
    }

    @Test
    void 比べた呼出しと値の違う引数は条件に含めない() {
        CallRecord counterpart = counterpart("lookup", LocalDateTime.of(2026, 1, 2, 3, 4), "x");
        start("lookup", LocalDateTime.of(2026, 1, 1, 3, 4), "x").returned("1");
        Made script = generate(0, counterpart);
        assertThat(script.notes()).isEmpty();
        assertThat(script.script()).endsWith("""
                 と同じ結果にする
                // arg0 は、比べた呼出しと値が違うので、条件に含めていません
                const recorded = () => {
                  if (arg1 === "x") return "1"
                  return proceed()  // 記録にない引数では、次のスタブか元の処理へ進む
                }
                recorded()""");
        assertThat(script.unconditional()).isNotNull();
        assertThat(script.unconditional().script()).endsWith(" と同じ結果にする\n\"1\"");
        assertThat(invoke("lookup", LocalDateTime.of(2026, 1, 3, 3, 4), "x")).isEqualTo("1");
        assertThat(invoke("lookup", "a", "y")).isEqualTo("元の処理: a");

        start("lookup", "a", "y").returned("1");
        script = generate(0, counterpart);
        assertThat(script.conditional()).isFalse();
        assertThat(comments(script)).containsExactly("// arg0 は、比べた呼出しと値が違うので、条件に含めていません",
                "// arg1 は、比べた呼出しと値が違うので、条件に含めていません",
                "// 条件にできる引数がないので、引数によらず、いつもこの結果を返します");
        assertThat(invoke("lookup", "b", "z")).isEqualTo("1");

        counterpart = counterpart("lookup", "a", "x");
        start("lookup", "a", "x").returned("1");
        assertThat(body(generate(0, counterpart))).contains("arg0 === \"a\" && arg1 === \"x\"");
    }

    @Test
    void 比べた呼出しの写しが消えていれば要約で比べる() {
        CallRecord counterpart = TestCalls.erased(counterpart("lookup", "a", "x"));
        start("lookup", "a", "y").returned("1");
        Made script = generate(0, counterpart);
        assertThat(comments(script)).containsExactly("// arg1 は、比べた呼出しと値が違うので、条件に含めていません");
        assertThat(body(script)).contains("if (arg0 === \"a\") return");
        assertThat(invoke("lookup", "a", "z")).isEqualTo("1");
        assertThat(invoke("lookup", "b", "y")).isEqualTo("元の処理: b");
    }

    /** 比べた相手と違う引数だけで結果が分かれていれば、区別できない。 */
    @Test
    void 条件から外した引数で結果が分かれていれば注意を示す() {
        CallRecord counterpart = counterpart("lookup", 3, "x");
        start("lookup", 1, "x").returned("1");
        start("lookup", 2, "x").returned("2");
        Made script = generate(1, counterpart);
        assertThat(script.notes()).singleElement().asString().startsWith("引数で区別できない呼出しに、結果の違うものがあります");
        assertThat(comments(script)).containsExactly("// arg0 は、比べた呼出しと値が違うので、条件に含めていません");
        assertThat(invoke("lookup", 4, "x")).isEqualTo("2");
        assertThat(invoke("lookup", 4, "y")).isEqualTo("元の処理: 4");
    }

    @Test
    void 同じ結果になる引数の組は一つの条件にまとめ要求した呼出しの結果を先頭にする() {
        start("lookup", "a", "x").returned("1");
        start("lookup", "b", "y").returned("1");
        Made script = generate(1);
        assertThat(script.notes()).isEmpty();
        assertThat(body(script)).isEqualTo("""
                const recorded = () => {
                  if ((arg0 === "b" && arg1 === "y") || (arg0 === "a" && arg1 === "x")) return "1"
                  return proceed()  // 記録にない引数では、次のスタブか元の処理へ進む
                }
                recorded()""");
        assertThat(invoke("lookup", "a", "x")).isEqualTo("1");
        assertThat(invoke("lookup", "b", "y")).isEqualTo("1");
        assertThat(invoke("lookup", "a", "y")).isEqualTo("元の処理: a");

        start("lookupLong", 1L).returned("奇数");
        start("lookupLong", 2L).returned("偶数");
        start("lookupLong", 3L).returned("奇数");
        start("lookupLong", 4L).returned("偶数");
        start("lookupLong", 4L).returned("偶数");
        script = generate(3);
        assertThat(script.notes()).isEmpty();
        assertThat(body(script)).isEqualTo("""
                const recorded = () => {
                  if (arg0 === 4 || arg0 === 2) return "偶数"
                  if (arg0 === 1 || arg0 === 3) return "奇数"
                  return proceed()  // 記録にない引数では、次のスタブか元の処理へ進む
                }
                recorded()""");
        assertThat(invoke("lookupLong", 3L)).isEqualTo("奇数");
        assertThat(invoke("lookupLong", 2L)).isEqualTo("偶数");
        assertThat(invoke("lookupLong", 5L)).isEqualTo("元の処理: 5");

        // いつも返す形では、結果の違う呼出しにも同じ結果を返す。
        assertThat(script.unconditional()).isNotNull();
        assertThat(script.unconditional().notes())
                .containsExactly("同じメソッドが 5 回呼ばれ、結果が違いますが、どの呼出しにも、この結果を返します");
        registerUnconditional(script);
        assertThat(invoke("lookupLong", 1L)).isEqualTo("偶数");
    }

    @Test
    void 同じ結果になる引数の組が多すぎればいつも返す() {
        IntStream.range(0, 50).forEach(i -> start("lookup", i, "x").returned("1"));
        Made script = generate(49);
        assertThat(script.conditional()).isTrue();
        assertThat(script.notes()).isEmpty();
        // 長い条件は、組ごとに改行する。
        assertThat(body(script)).contains("""
                  if ((arg0 === 49 && arg1 === "x")
                      || (arg0 === 0 && arg1 === "x")
                """);
        assertThat(invoke("lookup", 48, "x")).isEqualTo("1");
        assertThat(invoke("lookup", 50, "x")).isEqualTo("元の処理: 50");

        IntStream.range(0, 51).forEach(i -> start("lookup", i, "x").returned("1"));
        script = generate(0);
        assertThat(script.conditional()).isFalse();
        assertThat(script.unconditional()).isNull();
        assertThat(script.notes()).isEmpty();
        assertThat(comments(script)).containsExactly("// 引数の組が 51 あるので、引数によらず、いつもこの結果を返します");
        assertThat(invoke("lookup", 51, "x")).isEqualTo("1");
    }

    /** 対象アプリのコンストラクタが動くので、同じ値は1度だけ組み立てる。 */
    @Test
    void 同じ結果は一度だけ組み立てて確かめる() {
        for (String key : List.of("a", "b", "c")) {
            start("counted", key).returned(new Counted("同じ"));
        }
        start("counted", "d").returned(new Counted("違う"));
        Counted.count = 0;
        assertThat(generate(0).notes()).isEmpty();
        assertThat(Counted.count).isEqualTo(2);
    }

    @Test
    void 結果が違えば引数で分けて記録にない引数では元の処理を行う() {
        start("lookup", "a", "x").returned("1");
        start("lookup", "2", "x").returned("2");
        start("lookup", null, "x").returned(null);
        start("lookup", "e", "x").threw(new IllegalStateException("だめ"));
        Made script = generate(1);
        assertThat(script.notes()).isEmpty();
        assertThat(body(script)).isEqualTo("""
                const recorded = () => {
                  if (arg0 === "2" && arg1 === "x") return "2"
                  if (arg0 === "a" && arg1 === "x") return "1"
                  if (arg0 === null && arg1 === "x") return null
                  if (arg0 === "e" && arg1 === "x") throw new (Java.type("java.lang.IllegalStateException"))("だめ")
                  return proceed()  // 記録にない引数では、次のスタブか元の処理へ進む
                }
                recorded()""");
        assertThat(invoke("lookup", "a", "x")).isEqualTo("1");
        assertThat(invoke("lookup", "a", "z")).isEqualTo("元の処理: a");
        assertThat(invoke("lookup", "2", "x")).isEqualTo("2");
        assertThat(invoke("lookup", null, "x")).isNull();
        assertThat(catchThrowable(() -> invoke("lookup", "e", "x"))).hasMessage("だめ");
        assertThat(invoke("lookup", "c", "x")).isEqualTo("元の処理: c");
    }

    static Stream<Object> keys() {
        return Stream.of("a", 'a', true, (byte) 1, 1, 1L << 53, Long.MAX_VALUE, 1.5, 0.1f, new BigDecimal("1.50"),
                new BigInteger("123456789012345678901"), Status.ACTIVE, Rank.GOLD, LocalDate.of(2026, 1, 2),
                ZoneId.of("Asia/Tokyo"), new UUID(1, 2), Locale.JAPAN, new Date(1),
                Timestamp.from(Instant.parse("2026-01-02T03:04:05.000000006Z")), java.sql.Date.valueOf("2026-01-02"),
                new java.sql.Date(1_700_000_012_345L), java.sql.Time.valueOf("01:02:03"), Double.NaN, Float.NaN, -0.0,
                0.0, new byte[] { 1, -2 }, new byte[0]);
    }

    @ParameterizedTest
    @MethodSource("keys")
    void いろいろな型の引数で分けられる(Object key) {
        start("lookup", key, "").returned("一致");
        start("lookup", "ほか", "").returned("ほかの結果");
        generate(0);
        assertThat(invoke("lookup", key, "")).isEqualTo("一致");
        assertThat(invoke("lookup", "ほか", "")).isEqualTo("ほかの結果");
        assertThat(invoke("lookup", null, "")).isEqualTo("元の処理: null");
    }

    /** ハッシュ値などを想定する。長いものは、スクリプトに書かない。 */
    @Test
    void バイト列の引数は中身で比べ長いものは条件に使わない() {
        start("lookup", new byte[] { 1, 2, 3 }, "").returned("一致");
        Made script = generate(0);
        assertThat(script.conditional()).isTrue();
        assertThat(script.script()).contains(
                "if (Java.type(\"java.util.Objects\").deepEquals(arg0, Java.type(\"java.util.Base64\").getDecoder().decode(\"AQID\"))");
        assertThat(invoke("lookup", new byte[] { 1, 2, 3 }, "")).isEqualTo("一致");
        assertThat(invoke("lookup", new byte[] { 1, 2, 4 }, "")).asString().startsWith("元の処理: ");
        assertThat(invoke("lookup", List.of(1, 2, 3), "")).asString().startsWith("元の処理: ");

        start("lookup", new Ticket(new byte[] { 1, 2, 3 }, "bob"), "").returned("一致");
        assertThat(comments(generate(0))).containsExactly(
                "// arg0 は、Ticket であることと、hash、owner で見分けています");
        assertThat(invoke("lookup", new Ticket(new byte[] { 1, 2, 3 }, "bob"), "")).isEqualTo("一致");
        assertThat(invoke("lookup", new Ticket(new byte[] { 1, 2, 4 }, "bob"), "")).asString()
                .startsWith("元の処理: ");

        start("lookup", new byte[256], "").returned("上限");
        assertThat(comments(generate(0))).isEmpty();
        start("lookup", new byte[257], "").returned("長い");
        assertThat(comments(generate(0))).containsExactly("// arg0 は、写せない値なので、条件に含めていません");
    }

    @Test
    void 値を1つだけ包んだ型は中の値で見分ける() {
        start("lookup", new Email("a@example.com"), "").returned("一致");
        assertThat(generate(0).script()).contains("arg0?.value?.() === \"a@example.com\"");

        // 項目が、包んだ型のとき。
        start("lookup", new Invite(new Email("a@example.com"), "ja"), "").returned("一致");
        Made script = generate(0);
        assertThat(comments(script)).containsExactly("// arg0 は、Invite であることと、email、language で見分けています");
        assertThat(script.script()).contains("arg0?.email?.()?.value?.() === \"a@example.com\"");
        assertThat(invoke("lookup", new Invite(new Email("a@example.com"), "ja"), "")).isEqualTo("一致");
        assertThat(invoke("lookup", new Invite(new Email("b@example.com"), "ja"), "")).asString()
                .startsWith("元の処理: ");
        assertThat(invoke("lookup", new Invite(null, "ja"), "")).asString().startsWith("元の処理: ");
    }

    /** 招待した人の番号だけで見分けると、別の相手への招待にも効いてしまう。 */
    @Test
    void 取得メソッドだけが包んだ型を返すときも中の値で見分ける() {
        start("lookup", 1L, new Invite(new Email("a@example.com"), "ja").email().value()).returned("最初");
        start("describe", new Invitation(new Email("a@example.com"), 1)).returned("一致");
        Made script = generate(1);
        assertThat(script.notes()).isEmpty();
        assertThat(comments(script)).containsExactly("// arg0 は、Invitation であることと、email、invitedBy で見分けています");
        assertThat(script.script()).contains("arg0?.getEmail?.()?.value?.() === \"a@example.com\"");
        assertThat(invoke("describe", new Invitation(new Email("a@example.com"), 1))).isEqualTo("一致");
        assertThat(invoke("describe", new Invitation(new Email("b@example.com"), 1))).asString()
                .startsWith("元の処理: ");
    }

    @Test
    void リクエストの内容を表す項目を読めなければ絞らずに注意を示す() {
        start("lookup", 1L, "a@example.com").returned("最初");
        start("describe", new Notice("a@example.com", 1)).returned("一致");
        Made script = generate(1);
        assertThat(script.notes()).containsExactly(
                "arg0 の email は、リクエストの内容を表していますが、スクリプトから読めないので、条件に含めていません。別の内容のリクエストにも効くことがあります");
        assertThat(comments(script)).containsExactly("// arg0 は、Notice であることと、invitedBy、state で見分けています");

        // 番号は、違う意味のものがたまたま同じになることが多いので見ない。
        start("lookup", 101L, "").returned("最初");
        start("describe", new Notice("a@example.com", 1)).returned("一致");
        assertThat(generate(1).notes()).isEmpty();
        // 同じ値を、ほかの引数で見分けられる。
        start("describe", "a@example.com").returned("最初");
        start("lookup", new Notice("a@example.com", 1), "a@example.com").returned("一致");
        assertThat(generate(1).notes()).isEmpty();
        // 最初の呼出し自身では、どの項目も同じになる。
        start("describe", new Notice("a@example.com", 1)).returned("一致");
        assertThat(generate(0).notes()).isEmpty();
        // 比べた呼出しと値が違えば、読めても条件に含めないので、示さない。
        CallRecord counterpart = counterpart("describe", new Notice("b@example.com", 1));
        start("lookup", 1L, "a@example.com").returned("最初");
        start("describe", new Notice("a@example.com", 1)).returned("一致");
        assertThat(generate(1, counterpart).notes()).isEmpty();
    }

    @Test
    void 大きな整数の引数も正確に分ける() {
        start("lookupLong", 9007199254740993L).returned("一致");
        start("lookupLong", 1L).returned("ほかの結果");
        generate(0);
        assertThat(invoke("lookupLong", 9007199254740993L)).isEqualTo("一致");
        assertThat(invoke("lookupLong", 9007199254740992L)).isEqualTo("元の処理: 9007199254740992");
    }

    @Test
    void 引数で区別できなければ指定した呼出しの結果にして注意を示す() {
        start("describe", List.of(1)).returned("1");
        start("describe", List.of(2)).returned("2");
        Made script = generate(1);
        assertThat(body(script)).isEqualTo("\"2\"");
        assertThat(script.notes()).singleElement().asString().contains("2 回呼ばれ", "引数では区別できません");

        start("lookup", List.of(1), "x").returned("1");
        start("lookup", List.of(2), "x").returned("2");
        script = generate(1);
        assertThat(script.notes()).containsExactly("arg0 は、写せない値なので、条件に含めていません",
                "引数で区別できない呼出しに、結果の違うものがあります。そのうちの1つの結果を返します");
        assertThat(comments(script)).isEmpty();
        assertThat(invoke("lookup", List.of(1), "x")).isEqualTo("2");

        start("lookup", 0.0, "x").returned("1");
        start("lookup", -0.0, "x").returned("2");
        assertThat(generate(0).notes()).isEmpty();
        assertThat(invoke("lookup", -0.0, "x")).isEqualTo("2");

        start("lookup", List.of(1), "x").returned("1");
        start("lookup", List.of(2), "y").returned("2");
        assertThat(generate(0).notes()).containsExactly("arg0 は、写せない値なので、条件に含めていません");

        start("lookup", 1, "x").returned("1");
        start("lookup", 1L, "x").returned("2");
        assertThat(generate(1).notes()).containsExactly("arg0 の型が呼出しによって違うので、正しく分けられないことがあります");
        assertThat(invoke("lookup", 1L, "x")).isEqualTo("2");

        start("lookup", "a", "x").returned("1");
        start("lookup", "a", "x").returned("2");
        start("lookup", "b", "x").returned("3");
        script = generate(1);
        assertThat(script.notes()).singleElement().asString().startsWith("引数で区別できない呼出しに、結果の違うものがあります");
        assertThat(invoke("lookup", "a", "x")).isEqualTo("2");
        assertThat(invoke("lookup", "b", "x")).isEqualTo("3");
    }

    @Test
    void 結果を写せない呼出しと多すぎる引数の組は元の処理に任せて注意を示す() {
        start("lookup", "a", "x").returned("1");
        start("lookup", "big", "x").returned("a".repeat(10_001));
        Made script = generate(0);
        assertThat(script.notes()).singleElement().asString().contains("String(10001文字)", "元の処理を行います");
        assertThat(invoke("lookup", "big", "x")).isEqualTo("元の処理: big");

        IntStream.range(0, 60).forEach(i -> start("lookup", i, "x").returned("r" + i));
        script = generate(59);
        assertThat(script.notes()).singleElement().asString().startsWith("引数の組が 60 あるので、50 だけを書いています");
        assertThat(invoke("lookup", 59, "x")).isEqualTo("r59");
        assertThat(invoke("lookup", 58, "x")).isEqualTo("元の処理: 58");

        for (int i = 0; i < 1000; i++) {
            start("lookup", i, "x").returned("1");
        }
        assertThat(TestCalls.startUnlessFull(recording, new CallTarget("a.B", "c()"))).isNull();
        script = generate(0);
        assertThat(body(script)).isEqualTo("\"1\"");
        assertThat(script.notes()).singleElement().asString().startsWith("呼出しが多すぎて途中から記録していない");
    }

    /** 記録した引数、同じ値の引数、違う値の引数と、条件、使う項目。 */
    static Stream<Arguments> objects() {
        LocalDateTime at = LocalDateTime.of(2026, 1, 2, 3, 4);
        ZoneId zone = ZoneId.of("Asia/Tokyo");
        String date = "Java.type(\"java.util.Date\").from("
                + "Java.type(\"java.time.Instant\").parse(\"1970-01-01T00:00:00.001Z\")).equals(arg0?.madeAt?.())";
        return Stream.of(
                Arguments.of(new Slip("A1", "C1", 2, new BigDecimal("1.50"), null),
                        new Slip("A1", "C1", 2, new BigDecimal("1.50"), "ほか"),
                        new Slip("A1", "C1", 2, new BigDecimal("1.5"), null),
                        List.of("arg0?.slipNo?.() === \"A1\"", "arg0?.customerId?.() === \"C1\"",
                                "arg0?.quantity?.() === 2", "String(arg0?.amount?.()) === \"1.50\""),
                        "slipNo、customerId、quantity、amount"),
                Arguments.of(new Mark('a'), new Mark('a'), new Mark('b'), List.of("arg0?.value?.() === \"a\""), "value"),
                Arguments.of(new Count(3), new Count(3), new Count(4), List.of("arg0?.value?.() === 3"), "value"),
                Arguments.of(new Count((1L << 53) + 1), new Count((1L << 53) + 1), new Count(1L << 53),
                        List.of("String(arg0?.value?.()) === \"9007199254740993\""), "value"),
                Arguments.of(new Rate(0.0), new Rate(0.0), new Rate(-0.0), List.of("Object.is(arg0?.value?.(), 0.0)"),
                        "value"),
                Arguments.of(new Ratio(0.1f), new Ratio(0.1f), new Ratio(0.2f),
                        List.of("Object.is(arg0?.value?.(), Math.fround(0.1))"), "value"),
                Arguments.of(new Shipment(at, zone, new Date(1)), new Shipment(at, zone, new Date(1)),
                        new Shipment(at, zone, new Date(2)),
                        List.of("String(arg0?.shippedAt?.()) === \"2026-01-02T03:04\"",
                                "String(arg0?.zone?.()) === \"Asia/Tokyo\"", date),
                        "shippedAt、zone、madeAt"),
                Arguments.of(new Shipment(at, zone, new Date(1)), new Shipment(at, zone, new Date(1)),
                        new Shipment(at.plusNanos(1), zone, new Date(1)),
                        List.of("String(arg0?.shippedAt?.()) === \"2026-01-02T03:04\"",
                                "String(arg0?.zone?.()) === \"Asia/Tokyo\"", date),
                        "shippedAt、zone、madeAt"),
                Arguments.of(new Named("A1", 2), new Named("A1", 2), new Named("A1", 3),
                        List.of("arg0?.[\"注文番号\"]?.() === \"A1\"", "arg0?.[\"$数量\"]?.() === 2"), "注文番号、$数量"),
                Arguments.of(bob(), bob(), new Customer(1L, "bob", LocalDate.of(2026, 1, 2), Status.CLOSED),
                        List.of("arg0?.getId?.() === 1", "arg0?.getName?.() === \"bob\"",
                                "String(arg0?.getSince?.()) === \"2026-01-02\"",
                                "arg0?.getStatus?.()?.name?.() === \"ACTIVE\""),
                        "id、name、since、status"),
                // 親クラスの項目。
                Arguments.of(new Versioned(1L, 2, "a"), new Versioned(1L, 3, "a"), new Versioned(2L, 2, "a"),
                        List.of("arg0?.getId?.() === 1", "arg0?.getName?.() === \"bob\"",
                                "arg0?.getSecret?.() === \"a\""),
                        "id、name、secret"),
                Arguments.of(new Invoice(1L, "a"), new Invoice(1L, "a"), new Invoice(2L, "a"),
                        List.of("arg0?.getId?.() === 1", "arg0?.getTitle?.() === \"a\""), "id、title"),
                Arguments.of(new Visible("a", 1), new Visible("a", 2), new Visible("b", 1),
                        List.of("arg0?.getCode?.() === \"a\""), "code"),
                Arguments.of(new Shadowing(), new Shadowing(), new Invoice(2L, "親"), List.of("arg0?.getId?.() === 1"),
                        "id"),
                Arguments.of(new Payment(true, false, "a"), new Payment(true, false, "a"),
                        new Payment(false, false, "a"),
                        List.of("arg0?.isPaid?.() === true", "arg0?.isClosed?.() === false",
                                "arg0?.getIsbn?.() === \"a\""),
                        "paid、closed、isbn"),
                Arguments.of(new Form("a", Status.ACTIVE, 1L), new Form("a", Status.ACTIVE, 1L),
                        new Form("a", Status.CLOSED, 1L),
                        List.of("arg0?.code === \"a\"", "arg0?.status?.name?.() === \"ACTIVE\"", "arg0?.value === 1"),
                        "code、status、value"));
    }

    private static String isInstance(String variable, Class<?> type) {
        return variable + " instanceof Java.type(\"" + type.getName() + "\")";
    }

    private static void assertCondition(Made script, List<String> conditions) {
        String line = String.join(" && ", conditions);
        assertThat(conditions).isNotEmpty();
        assertThat(body(script))
                .contains("  if (" + (line.length() <= 80 ? line : String.join("\n      && ", conditions)) + ") return ");
    }

    @ParameterizedTest
    @MethodSource("objects")
    void オブジェクトの引数は中の値が同じときだけ結果を返す(Object recorded, Object same, Object other,
            List<String> conditions, String items) {
        start("describe", recorded).returned("記録");
        Made script = generate(0);
        assertThat(script.conditional()).isTrue();
        assertThat(script.notes()).isEmpty();
        assertThat(comments(script)).containsExactly(
                "// arg0 は、" + recorded.getClass().getSimpleName() + " であることと、" + items + " で見分けています");
        assertCondition(script, Stream
                .concat(Stream.of(isInstance("arg0", recorded.getClass())), conditions.stream()).toList());
        assertThat(invoke("describe", recorded)).isEqualTo("記録");
        assertThat(invoke("describe", same)).isEqualTo("記録");
        // null や別のクラスでも、例外にならない。
        for (Object each : Arrays.asList(other, null, "a", 1, true, Status.ACTIVE, List.of(1), Map.of("a", 1),
                new Tags(Set.of()), new Object(), new int[] { 1 }, (Runnable) () -> {
                })) {
            assertThat(invoke("describe", each)).isEqualTo("元の処理: " + each);
        }
        registerUnconditional(script);
        assertThat(invoke("describe", other)).isEqualTo("記録");
    }

    /** 中の値が同じでも、別の種類のイベントなら、差し替えてはならない。 */
    @ParameterizedTest
    @ValueSource(strings = { "describe", "publish" })
    void 宣言の型が広い引数ではクラスも条件にして中の値が同じ別のクラスでは元の処理を行う(String method) {
        start(method, new Placed("A1")).returned("記録");
        start(method, new Placed("A2")).returned("記録");
        Made script = generate(0);
        assertThat(script.notes()).isEmpty();
        assertThat(script.script()).endsWith("""
                 と同じ結果にする
                // arg0 は、Placed であることと、orderNo で見分けています
                const recorded = () => {
                  if ((arg0 instanceof Java.type("%1$s")
                          && arg0?.orderNo?.() === "A1")
                      || (arg0 instanceof Java.type("%1$s")
                          && arg0?.orderNo?.() === "A2")) return "記録"
                  return proceed()  // 記録にない引数では、次のスタブか元の処理へ進む
                }
                recorded()""".formatted(Placed.class.getName()));
        assertThat(invoke(method, new Placed("A1"))).isEqualTo("記録");
        assertThat(invoke(method, new Placed("A2"))).isEqualTo("記録");
        // Numbered は、同じ名前の、引数のあるメソッドを持つ。
        for (Object other : Arrays.asList(new Placed("A3"), new Shipped("A1"), new Numbered(), null)) {
            assertThat(invoke(method, other)).isEqualTo("元の処理: " + other);
        }
    }

    static Stream<Arguments> impostors() {
        return Stream.of(
                // JavaScript の値にも length がある。
                Arguments.of(new Rope(3), List.of("abc", 3, List.of(1, 2, 3), new int[] { 1, 2, 3 }, Map.of("length", 3))),
                // status は、列挙型の項目と、引数のあるメソッド。
                Arguments.of(new Form("a", Status.ACTIVE, 1), List.of(new Numbered(), Map.of("code", "a"))),
                // 公開されていないクラスは、名前で見分ける。
                Arguments.of(new Draft(1L, "a"), List.of(new Invoice(1L, "a"), new Numbered(), "a", 'a', 1, 1L, 1.5, true,
                        BigDecimal.ONE, LocalDate.of(2026, 1, 2), new Date(1), Status.ACTIVE, List.of(1), Map.of(),
                        Optional.of(1), new int[] { 1 }, new Object(), Draft.class, (Runnable) () -> {
                        })));
    }

    @ParameterizedTest
    @MethodSource("impostors")
    void 別のクラスの同じ名前のメンバーに当たっても例外にならず元の処理を行う(Object recorded, List<Object> others) {
        start("describe", recorded).returned("記録");
        generate(0);
        assertThat(invoke("describe", recorded)).isEqualTo("記録");
        assertThat(invoke("describe", new Object[] { null })).isEqualTo("元の処理: null");
        for (Object other : others) {
            assertThat(invoke("describe", other)).isEqualTo("元の処理: " + other);
        }
    }

    @Test
    void 宣言の型が記録したクラスならクラスを条件にせず親クラスなら条件にする() {
        Invoice invoice = new Invoice(1L, "a");
        Draft draft = new Draft(1L, "a");
        start("bill", invoice).returned("記録");
        Made script = generate(0);
        assertThat(comments(script)).containsExactly("// arg0 は、id、title で見分けています");
        assertCondition(script, List.of("arg0?.getId?.() === 1", "arg0?.getTitle?.() === \"a\""));
        assertThat(invoke("bill", invoice)).isEqualTo("記録");
        assertThat(invoke("bill", new Object[] { null })).isEqualTo("元の処理: null");

        start("bill", draft).returned("記録");
        script = generate(0);
        assertThat(comments(script)).containsExactly("// arg0 は、Draft であることと、id、title で見分けています");
        assertCondition(script, List.of("arg0?.getClass?.()?.getName() === \"" + Draft.class.getName() + "\"",
                "arg0?.getId?.() === 1", "arg0?.getTitle?.() === \"a\""));
        assertThat(invoke("bill", draft)).isEqualTo("記録");
        assertThat(invoke("bill", invoice)).isEqualTo("元の処理: " + invoice);
    }

    /** 記録した呼出しから作り、そのまま登録する。 */
    private Made generateSave(Class<?> store) {
        TestCalls.start(recording, new CallTarget(store.getName(), "save(java.lang.Object)"),
                new Slip("A1", "C1", 2, BigDecimal.ONE, null)).returned("記録");
        return generate(0);
    }

    @Test
    void 総称型の引数は対象のクラスで解決した型が記録したクラスならクラスを条件にしない() {
        Made script = generateSave(SlipStore.class);
        assertThat(comments(script)).containsExactly("// arg0 は、slipNo、customerId、quantity、amount で見分けています");
        assertThat(body(script)).doesNotContain("instanceof");
        AspectJProxyFactory factory = new AspectJProxyFactory(new SlipStoreImpl());
        factory.addAspect(new StubAspect(new StubInterception(registry, scriptEvaluator, valueConverter)));
        SlipStore store = factory.getProxy();
        assertThat(store.save(new Slip("A1", "C1", 2, BigDecimal.ONE, null))).isEqualTo("記録");
        assertThat(store.save(new Slip("A2", "C1", 2, BigDecimal.ONE, null))).startsWith("元の処理: ");
        assertThat(store.save(null)).isEqualTo("元の処理: null");

        // 対象のクラスからは、引数の型が分からない。
        script = generateSave(Store.class);
        assertThat(comments(script))
                .containsExactly("// arg0 は、Slip であることと、slipNo、customerId、quantity、amount で見分けています");
        assertThat(body(script)).contains("  if (" + isInstance("arg0", Slip.class) + "\n      && ");
    }

    static Stream<Object> unusable() {
        return Stream.of(new Closed(), new Hidden("a", 1), new Enclosing.Inner("a"),
                new Tags(Set.of("a")), new Holder(bob()), new Customer(null, null, null, null));
    }

    @ParameterizedTest
    @MethodSource("unusable")
    void 使える項目のないオブジェクトは条件に含めない(Object value) {
        String comment = "arg0 は、スクリプトから読める単純な値がないので、条件に含めていません";
        start("describe", value).returned("1");
        Made script = generate(0);
        assertThat(script.conditional()).isFalse();
        assertThat(script.notes()).isEmpty();
        assertThat(script.script()).endsWith(" と同じ結果にする\n// " + comment
                + "\n// 条件にできる引数がないので、引数によらず、いつもこの結果を返します\n\"1\"");

        start("lookup", value, "x").returned("1");
        script = generate(0);
        assertThat(script.conditional()).isTrue();
        assertThat(script.notes()).isEmpty();
        assertThat(comments(script)).containsExactly("// " + comment);
        assertThat(invoke("lookup", null, "x")).isEqualTo("1");

        // 結果が違えば、正しく分けられないおそれがある。
        start("lookup", value, "x").returned("1");
        start("lookup", value, "y").returned("2");
        script = generate(0);
        assertThat(script.notes()).containsExactly(comment);
        assertThat(comments(script)).isEmpty();
    }

    @Test
    void 型の違うオブジェクトやnullが混ざる引数は条件に含めない() {
        String comment = "arg0 は、呼出しによって null や別の型になるので、条件に含めていません";
        for (Object other : Arrays.asList(null, "a", new Count(1))) {
            start("lookup", new Mark('a'), "x").returned("1");
            start("lookup", other, "x").returned("1");
            Made script = generate(0);
            assertThat(comments(script)).containsExactly("// " + comment);
            assertThat(body(script)).contains("if (arg1 === \"x\") return \"1\"");
            start("lookup", other, "x").returned("1");
            start("lookup", new Mark('a'), "y").returned("2");
            assertThat(generate(0).notes()).containsExactly(comment);
        }
    }

    /** 処理の途中で決まる値(ここでは金額)は、ほかのスタブを替えただけで変わる。 */
    @Test
    void 最初の呼出しの引数と同じ値の項目があればそれだけを使う() {
        Slip slip = new Slip("A1", "C1", 2, new BigDecimal("1.50"), null);
        start("lookup", "C1", "A1").returned("最初");
        start("enter", slip).returned("記録");
        Made script = generate(1);
        assertThat(comments(script)).containsExactly("// arg0 は、slipNo、customerId で見分けています");
        assertCondition(script, List.of("arg0?.slipNo?.() === \"A1\"", "arg0?.customerId?.() === \"C1\""));
        assertThat(invoke("enter", new Slip("A1", "C1", 9, new BigDecimal("9"), "ほか"))).isEqualTo("記録");
        assertThat(invoke("enter", new Slip("A2", "C1", 2, new BigDecimal("1.50"), null))).asString()
                .startsWith("元の処理: ");

        // オブジェクトの中の値とも比べる。
        start("describe", new Form("C1", Status.ACTIVE, new BigDecimal("1.50"))).returned("最初");
        start("enterAs", slip, "x").returned("記録");
        script = generate(1);
        assertThat(comments(script)).containsExactly("// arg0 は、customerId、amount で見分けています");
        assertCondition(script, List.of("arg0?.customerId?.() === \"C1\"", "String(arg0?.amount?.()) === \"1.50\"",
                "arg1 === \"x\""));
        assertThat(invoke("enterAs", new Slip("A2", "C1", 9, new BigDecimal("1.50"), null), "x")).isEqualTo("記録");
    }

    /** 認証の引数は、どのリクエストでも同じなので、見分けに使えない。 */
    @Test
    void コントローラに入る前の呼出しの引数は見ない() {
        start("lookup", "C1", "").returned("認証");
        recording.enterHandler();
        start("lookup", "A1", "").returned("最初");
        start("enter", new Slip("A1", "C1", 2, new BigDecimal("1.50"), null)).returned("記録");
        assertThat(comments(generate(2))).containsExactly("// arg0 は、slipNo で見分けています");
    }

    @Test
    void 最初の呼出しの引数と同じ値の項目がなければ宣言の順に10個まで使う() {
        Wide wide = Wide.from(1);
        // 型か表記が違えば、同じ値ではない。
        start("lookup", 1L, "2").returned("最初");
        start("total", wide).returned("記録");
        Made script = generate(1);
        assertThat(comments(script)).containsExactly("// arg0 は、a、b、c、d、e、f、g、h、i、j で見分けています");
        assertThat(invoke("total", new Wide(1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 0, 0))).isEqualTo("記録");
        assertThat(invoke("total", new Wide(1, 2, 3, 4, 5, 6, 7, 8, 9, 0, 11, 12))).asString()
                .startsWith("元の処理: ");

        // どの呼出しでも同じ値のものだけが、リクエストの内容を表す。
        start("lookup", 1, "").returned("最初");
        start("total", wide).returned("記録");
        start("total", Wide.from(21)).returned("記録");
        assertThat(comments(generate(1))).containsExactly("// arg0 は、a、b、c、d、e、f、g、h、i、j で見分けています");

        // 引数そのものが同じ値でも、項目は絞らない。
        start("lookup", "x", "").returned("最初");
        start("enterAs", new Slip("A1", "C1", 2, BigDecimal.ONE, null), "x").returned("記録");
        assertThat(comments(generate(1)))
                .containsExactly("// arg0 は、slipNo、customerId、quantity、amount で見分けています");
    }

    @Test
    void 結果が違うときは項目を絞り込まずすべて使って分ける() {
        start("lookup", 1, "").returned("最初");
        start("total", Wide.from(1)).returned("1");
        start("total", new Wide(1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 0)).returned("2");
        Made script = generate(1);
        assertThat(script.notes()).isEmpty();
        assertThat(comments(script)).containsExactly("// arg0 は、a、b、c、d、e、f、g、h、i、j、k、l で見分けています");
        assertThat(invoke("total", Wide.from(1))).isEqualTo("1");
        assertThat(invoke("total", new Wide(1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 0))).isEqualTo("2");
        assertThat(invoke("total", Wide.from(2))).asString().startsWith("元の処理: ");
    }

    @Test
    void 比べた呼出しと値の違う項目は条件に含めない() {
        CallRecord counterpart = counterpart("describe", new Slip("A1", "C1", 3, new BigDecimal("1.5"), null));
        start("describe", new Slip("A1", "C1", 2, new BigDecimal("1.50"), null)).returned("1");
        Made script = generate(0, counterpart);
        assertThat(script.notes()).isEmpty();
        assertThat(comments(script)).containsExactly("// arg0 は、Slip であることと、slipNo、customerId で見分けています");
        assertThat(invoke("describe", new Slip("A1", "C1", 4, new BigDecimal("4"), null))).isEqualTo("1");

        // 最初の呼出しの引数と同じ値の項目でも、除く。
        start("lookup", 2, "").returned("最初");
        start("describe", new Slip("A1", "C1", 2, new BigDecimal("1.50"), null)).returned("1");
        assertThat(comments(generate(1, counterpart))).containsExactly("// arg0 は、Slip であることと、slipNo、customerId で見分けています");

        for (Object other : Arrays.asList(null, "A1", new Mark('a'),
                new Slip("A2", "C2", 9, new BigDecimal("9"), null))) {
            counterpart = counterpart("describe", other);
            start("describe", new Slip("A1", "C1", 2, new BigDecimal("1.50"), null)).returned("1");
            script = generate(0, counterpart);
            assertThat(script.conditional()).isFalse();
            assertThat(comments(script)).containsExactly("// arg0 は、比べた呼出しと値が違うので、条件に含めていません",
                    "// 条件にできる引数がないので、引数によらず、いつもこの結果を返します");
        }
    }

    @Test
    void 比べた呼出しの写しが消えていれば引数全体の要約が同じときだけ項目を使う() {
        CallRecord erased = TestCalls.erased(counterpart("enterAs", new Slip("A1", "C1", 2, BigDecimal.ONE, null), "x"));
        start("enterAs", new Slip("A1", "C1", 2, BigDecimal.ONE, null), "x").returned("1");
        assertThat(comments(generate(0, erased)))
                .containsExactly("// arg0 は、slipNo、customerId、quantity、amount で見分けています");

        start("enterAs", new Slip("A1", "C1", 2, BigDecimal.TWO, null), "x").returned("1");
        Made script = generate(0, erased);
        assertThat(comments(script)).containsExactly("// arg0 は、比べた呼出しと値が違うので、条件に含めていません");
        assertThat(body(script)).contains("if (arg1 === \"x\") return");
    }

    @Test
    void 二つのオブジェクトの引数では最初の呼出しの引数と同じ値のものだけを使う() {
        start("lookup", "A1", "C2").returned("最初");
        start("link", new Slip("A1", "C1", 2, BigDecimal.ONE, null), new Slip("B1", "C2", 3, BigDecimal.TWO, null))
                .returned("記録");
        Made script = generate(1);
        assertThat(comments(script)).containsExactly("// arg0 は、Slip であることと、slipNo で見分けています",
                "// arg1 は、Slip であることと、customerId で見分けています");
        assertCondition(script, List.of(isInstance("arg0", Slip.class), "arg0?.slipNo?.() === \"A1\"",
                isInstance("arg1", Slip.class), "arg1?.customerId?.() === \"C2\""));

        start("lookup", "A1", "").returned("最初");
        start("link", new Mark('a'), new Slip("A1", "C1", 2, BigDecimal.ONE, null)).returned("記録");
        script = generate(1);
        assertThat(comments(script)).containsExactly("// arg0 は、ほかの引数の項目で見分けているので、条件に含めていません",
                "// arg1 は、Slip であることと、slipNo で見分けています");
        assertCondition(script, List.of(isInstance("arg1", Slip.class), "arg1?.slipNo?.() === \"A1\""));
        assertThat(invoke("link", null, new Slip("A1", "C1", 9, BigDecimal.ONE, null))).isEqualTo("記録");
        assertThat(invoke("link", new Mark('a'), null)).asString().startsWith("元の処理: ");

        // 10個までの数え方は、引数を通して続ける。
        start("lookup", "", "").returned("最初");
        start("link", Wide.from(1), new Mark('a')).returned("記録");
        assertThat(comments(generate(1))).containsExactly("// arg0 は、Wide であることと、a、b、c、d、e、f、g、h、i、j で見分けています",
                "// arg1 は、ほかの引数の項目で見分けているので、条件に含めていません");
    }

    @Test
    void オブジェクトの引数でも呼出しごとに分け長い条件は読みやすく改行する() {
        start("enterAs", new Slip("A1", "長い顧客の番号", 1, BigDecimal.ONE, null), "x").returned("1");
        start("enterAs", new Slip("A2", "長い顧客の番号", 2, BigDecimal.ONE, null), "x").returned("1");
        start("enterAs", new Slip("A3", "C1", 3, BigDecimal.ONE, null), "x").returned("2");
        Made script = generate(0);
        assertThat(script.notes()).isEmpty();
        assertThat(body(script)).isEqualTo("""
                const recorded = () => {
                  if ((arg0?.slipNo?.() === "A1"
                          && arg0?.customerId?.() === "長い顧客の番号"
                          && arg0?.quantity?.() === 1
                          && String(arg0?.amount?.()) === "1"
                          && arg1 === "x")
                      || (arg0?.slipNo?.() === "A2"
                          && arg0?.customerId?.() === "長い顧客の番号"
                          && arg0?.quantity?.() === 2
                          && String(arg0?.amount?.()) === "1"
                          && arg1 === "x")) return "1"
                  if (arg0?.slipNo?.() === "A3"
                      && arg0?.customerId?.() === "C1"
                      && arg0?.quantity?.() === 3
                      && String(arg0?.amount?.()) === "1"
                      && arg1 === "x") return "2"
                  return proceed()  // 記録にない引数では、次のスタブか元の処理へ進む
                }
                recorded()""");
        assertThat(invoke("enterAs", new Slip("A2", "長い顧客の番号", 2, BigDecimal.ONE, null), "x")).isEqualTo("1");
        assertThat(invoke("enterAs", new Slip("A3", "C1", 3, BigDecimal.ONE, null), "x")).isEqualTo("2");
        assertThat(invoke("enterAs", new Slip("A3", "C1", 2, BigDecimal.ONE, null), "x")).asString()
                .startsWith("元の処理: ");
    }

    @Test
    void 結果が違うときに見分けに使えない項目があれば注意を示す() {
        start("enter", new Slip("A1", "C1", 1, BigDecimal.ONE, "a")).returned("1");
        start("enter", new Slip("A2", "C1", 1, BigDecimal.ONE, null)).returned("2");
        Made script = generate(0);
        assertThat(script.notes()).containsExactly("arg0 の memo は、見分けに使えないので、条件に含めていません");
        assertThat(comments(script)).containsExactly("// arg0 は、slipNo、customerId、quantity、amount で見分けています");

        Customer bob = bob();
        start("describe", bob).returned("1");
        start("describe", bob).returned("2");
        assertThat(generate(0).notes()).containsExactly("arg0 の orders は、見分けに使えないので、条件に含めていません",
                "引数で区別できない呼出しに、結果の違うものがあります。そのうちの1つの結果を返します");

        start("describe", new Form("a", Status.ACTIVE, 1)).returned("1");
        start("describe", new Form("a", Status.ACTIVE, 1L)).returned("2");
        assertThat(generate(0).notes())
                .containsExactly("arg0 の value の型が呼出しによって違うので、正しく分けられないことがあります");

        // 値を包む型が違えば、中の値の読み方も違う。
        start("describe", new Form("a", Status.ACTIVE, new Email("a@example.com"))).returned("1");
        start("describe", new Form("a", Status.ACTIVE, new Placed("a@example.com"))).returned("2");
        assertThat(generate(0).notes()).containsExactly("arg0 の value は、見分けに使えないので、条件に含めていません",
                "引数で区別できない呼出しに、結果の違うものがあります。そのうちの1つの結果を返します");
    }

    @Test
    void 項目の組が多すぎれば見分けに使う項目を示さずいつも返す() {
        IntStream.range(0, 51).forEach(i -> start("describe", new Count(i)).returned("1"));
        Made script = generate(0);
        assertThat(script.conditional()).isFalse();
        assertThat(comments(script)).containsExactly("// 引数の組が 51 あるので、引数によらず、いつもこの結果を返します");
    }

    /** ラムダ式のクラスのメソッドには、総称型の情報がない。 */
    @Test
    void ラムダ式のBeanでも宣言の型の値を返す() {
        CustomerFinder target = _ -> Samples.original();
        AspectJProxyFactory factory = new AspectJProxyFactory(target);
        factory.addAspect(new StubAspect(new StubInterception(registry, scriptEvaluator, valueConverter)));
        CustomerFinder finder = factory.getProxy();

        TestCalls.start(recording, new CallTarget(CustomerFinder.class.getName(), "find(java.lang.String)"), "a")
                .returned(Optional.of(bob()));
        assertThat(generate(0).notes()).isEmpty();
        assertThat(finder.find("a").map(Customer::getName)).contains("bob");
    }

    /** {@code JdbcTemplate} の結果の列名は大文字のことが多く、アプリは小文字で引くことがある。 */
    @Test
    void 大文字と小文字を区別しないMapは区別するものになることを示す() {
        LinkedCaseInsensitiveMap<Object> row = new LinkedCaseInsensitiveMap<>();
        row.put("ORDER_NO", "A-1");
        Made script = generate("row", row);
        assertThat(body(script)).isEqualTo("({ORDER_NO: \"A-1\"})");
        assertThat(script.notes()).containsExactly("戻り値 は、キーの大文字と小文字を区別する Map になります(記録では区別しません)");
        assertThat(generate("row", Map.of("ORDER_NO", "A-1")).notes()).isEmpty();
    }

    /** 採番した番号を引数のオブジェクトに入れる処理では、スタブにすると、番号が null のまま進む。 */
    @Test
    void 元の処理が書き換える引数の項目をどちらの形でも示す() {
        Registration registration = new Registration("A-1");
        CallRecording call = start("describe", registration);
        registration.id = 5L;
        call.returned("1");
        Made script = generate(0);
        assertThat(script.notes()).containsExactly("arg0 の id は、元の処理が書き換えますが、このスタブでは書き換えません");
        assertThat(script.script()).contains("\n// 注意: arg0 の id は、元の処理が書き換えますが");
        assertThat(script.unconditional()).isNotNull();
        assertThat(script.unconditional().notes()).isEqualTo(script.notes());

        // 同じメソッドの、どの呼出しで変わったものも示す。
        Registration left = new Registration("A-1");
        Registration right = new Registration("A-2");
        start("link", left, 1).returned("1");
        call = start("link", left, right);
        left.id = 1L;
        left.contact = new Email("a@example.com");
        right.contact = new Email("b@example.com");
        call.returned("1");
        assertThat(generate(0).notes()).containsExactly("arg0 の id、contact は、元の処理が書き換えますが、このスタブでは書き換えません",
                "arg1 の contact は、元の処理が書き換えますが、このスタブでは書き換えません");
    }

    @Test
    void 変わっていない引数と例外で終わった呼出しの引数は示さない() {
        Registration registration = new Registration("A-1");
        registration.lines = new ArrayList<>(List.of(1));
        start("describe", registration).returned("1");
        assertThat(generate(0).notes()).isEmpty();
        CallRecording call = start("describe", registration);
        registration.id = 5L;
        call.threw(new IllegalStateException("だめ"));
        assertThat(generate(0).notes()).isEmpty();
        // 引数がなくても、オブジェクトでなくてもよい。
        start("lookup", null, "x").returned("1");
        assertThat(generate(0).notes()).isEmpty();
    }

    /** 同じ日に2回送ると同じ値なので、比べても分からない。翌日から効かなくなる。 */
    @Test
    void リクエストの内容にない日付や日時は条件に含めない() {
        LocalDate today = LocalDate.of(2026, 1, 2);
        start("describe", "C1").returned("最初");
        start("lookup", today, "C1").returned("1");
        Made script = generate(1);
        assertThat(script.notes()).isEmpty();
        assertThat(comments(script)).containsExactly("// arg0 は、日付や日時で、リクエストの内容に同じ値がないので、条件に含めていません");
        assertThat(body(script)).contains("if (arg1 === \"C1\") return \"1\"");
        assertThat(script.name()).isEqualTo("C1");
        assertThat(invoke("lookup", today.plusDays(1), "C1")).isEqualTo("1");
        assertThat(invoke("lookup", today, "C2")).isEqualTo("元の処理: 2026-01-02");

        // オブジェクトの項目も同じ。
        start("lookup", 9, "").returned("最初");
        start("describe", bob()).returned("1");
        assertThat(comments(generate(1))).containsExactly("// arg0 は、Customer であることと、id、name、status で見分けています");

        // 1つも残らなければ、条件にできる引数がないのと同じ。
        start("lookup", 9, "").returned("最初");
        start("describe", LocalDateTime.of(2026, 1, 2, 3, 4)).returned("1");
        script = generate(1);
        assertThat(script.conditional()).isFalse();
        assertThat(comments(script)).containsExactly("// arg0 は、日付や日時で、リクエストの内容に同じ値がないので、条件に含めていません",
                "// 条件にできる引数がないので、引数によらず、いつもこの結果を返します");
    }

    /** 配達日など。文字列で受け取って、日付に変えて渡すことや、要求の内側にあることもある。 */
    @Test
    void リクエストの内容にある日付は条件に残す() {
        LocalDate delivery = LocalDate.of(2026, 1, 2);
        for (Object request : List.of(delivery, "2026-01-02", new Holder(delivery),
                new Holder(new Holder(List.of(new Tags(Set.of("a")), delivery))))) {
            start("describe", request).returned("最初");
            start("lookup", delivery, "C1").returned("1");
            Made script = generate(1);
            assertThat(comments(script)).as("%s", request).isEmpty();
            assertThat(body(script)).contains("String(arg0) === \"2026-01-02\" && arg1 === \"C1\"");
        }
        // 最初の処理自身の引数は、リクエストの内容とみなす。
        start("describe", delivery).returned("1");
        assertThat(comments(generate(0))).isEmpty();
    }

    /** 外すと、違う日の結果を区別できなくなる。 */
    @Test
    void 日付だけで結果が分かれていれば条件に残して注意を示す() {
        LocalDate day = LocalDate.of(2026, 1, 2);
        start("describe", "C1").returned("最初");
        start("lookup", day, "C1").returned("1");
        start("lookup", day.plusDays(1), "C1").returned("2");
        Made script = generate(1);
        assertThat(script.notes()).containsExactly(
                "arg0 は、日付や日時で、リクエストの内容に同じ値がないので、日が変わると、このスタブが効かなくなることがあります");
        assertThat(invoke("lookup", day, "C1")).isEqualTo("1");
        assertThat(invoke("lookup", day.plusDays(1), "C1")).isEqualTo("2");
        // 型も違えば、どちらも示す。
        start("describe", "C1").returned("最初");
        start("lookup", day, "C1").returned("1");
        start("lookup", day.atStartOfDay(), "C1").returned("2");
        assertThat(generate(1).notes()).containsExactly(
                "arg0 は、日付や日時で、リクエストの内容に同じ値がないので、日が変わると、このスタブが効かなくなることがあります",
                "arg0 の型が呼出しによって違うので、正しく分けられないことがあります");
        // 日付がどの呼出しでも同じなら、見分けるのに役立たない。
        start("describe", "C1").returned("最初");
        start("lookup", day, "C1").returned("1");
        start("lookup", day, "C2").returned("2");
        script = generate(1);
        assertThat(script.notes()).isEmpty();
        assertThat(comments(script)).containsExactly("// arg0 は、日付や日時で、リクエストの内容に同じ値がないので、条件に含めていません");
        // 結果が同じなら、外しても困らない。
        start("describe", "C1").returned("最初");
        start("lookup", day, "C1").returned("1");
        start("lookup", day.plusDays(1), "C1").returned("1");
        assertThat(comments(generate(1))).containsExactly("// arg0 は、日付や日時で、リクエストの内容に同じ値がないので、条件に含めていません");
    }

    /** [P1,P2] の注文と [P1,P3] の注文の分が、同じ名前で置き換わらないようにする。 */
    @Test
    void 引数の組が2つ以上あれば名前にすべてを使いどの呼出しから作っても同じにする() {
        start("describe", "P1").returned("1");
        start("describe", "P2").returned("2");
        start("describe", "P1").returned("1");
        RequestRecord record = finish();
        assertThat(record.calls()).extracting(call -> Made.of(generator.generate(record, call, null)).name())
                .containsOnly("P1;P2");
        start("describe", "P1").returned("1");
        start("describe", "P3").returned("2");
        assertThat(generate(0).name()).isEqualTo("P1;P3");
        start("lookup", "P1", "x").returned("1");
        assertThat(generate(0).name()).isEqualTo("P1,x");
    }
}
