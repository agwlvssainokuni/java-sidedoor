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

package cherry.sidedoor.record;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.stream.Stream;

import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

import cherry.sidedoor.value.SecretMask;
import cherry.sidedoor.value.ValueDifferences;
import cherry.sidedoor.value.ValueSnapshot;
import cherry.sidedoor.value.ValueSnapshot.Fields;
import cherry.sidedoor.value.ValueSnapshot.Omitted;
import cherry.sidedoor.value.ValueSnapshot.Scalar;

/** 秘密の値を、要約、写し、目印、リクエスト、例外のどこにも残さないこと。 */
class SecretMaskTest {

    /** 平文。どのテストでも、記録のどこにも現れてはならない。 */
    private static final String PLAIN = "open-sesame";

    private static final String BCRYPT = "$2a$10$N9qo8uLOickgx2ZMRZoMyeIjZAgcfl7p92ldGxad68LJZdL17lhWy";

    private static final String MARK = "\\*\\*\\*\\([0-9a-f]{6}\\)";

    private static final CallTarget LOGIN = new CallTarget("a.AuthService", "login()");

    private static final CallTarget ENCODE = new CallTarget("a.security.PasswordEncoder", "encode()");

    enum Status {
        EXPIRED
    }

    record Login(String email, String password) {
    }

    record User(long id, String email, @Nullable String passwordHash, Status passwordStatus, boolean passwordExpired) {
    }

    /** 引数や項目の名前からは分からなくても、型の名前から分かるもの。 */
    record HashedPassword(String value) {
    }

    record Change(long userId, HashedPassword before, HashedPassword after) {
    }

    /** 項目の名前からは分からないので、型の名前で見分ける。 */
    record PasswordHistory(long id, String userName, String digest, LocalDate since) {
    }

    record Credential(int id, String value, String email) {
    }

    record Account(String name, Credential secret, List<String> oldPasswords) {
    }

    record Email(String value) {
    }

    private CallRecorder recorder = new CallRecorder();

    private RequestRecording recording = recorder.start("POST /");

    private void call(CallTarget target, String @Nullable [] parameters, @Nullable Object... arguments) {
        CallRecording call = recording.start(target, "", false, false, parameters, arguments);
        assertThat(call).isNotNull();
        call.returned(null);
    }

    private void result(CallTarget target, Object value) {
        CallRecording call = recording.start(target, "", false, false, null, new Object[0]);
        assertThat(call).isNotNull();
        call.returned(value);
    }

    /** ここまでの記録を終える。 */
    private RequestRecord finish() {
        recorder.finish(recording, 200);
        recording = recorder.start("POST /");
        RequestRecord record = recorder.records().getFirst();
        assertThat(record.toString()).doesNotContain(PLAIN, BCRYPT);
        return record;
    }

    private CallRecord only() {
        assertThat(finish().calls()).hasSize(1);
        return recorder.records().getFirst().calls().getFirst();
    }

    private static @Nullable String text(CallRecord call) {
        assertThat(call.result()).isNotNull();
        return call.result().text();
    }

    private static void assertSecret(@Nullable ValueSnapshot value) {
        assertThat(value).isInstanceOfSatisfying(Omitted.class, omitted -> {
            assertThat(omitted.isSecret()).isTrue();
            assertThat(omitted.mark()).matches(MARK);
        });
    }

    @Test
    void 引数の名前で見分けてほかの引数は残す() {
        call(LOGIN, new String[] { "email", "rawPassword", "remember" }, "a@example.com", PLAIN, true);
        CallRecord call = only();
        assertThat(call.arguments().get(0)).isEqualTo("\"a@example.com\"");
        assertThat(call.arguments().get(1)).matches(MARK);
        assertThat(call.arguments().get(2)).isEqualTo("true");
        assertThat(call.argumentValues().get(0)).isEqualTo(new Scalar(String.class, "a@example.com"));
        assertSecret(call.argumentValues().get(1));
    }

    @Test
    void 同じ値は同じ印になり違う値は違う印になる() {
        String[] names = { "password" };
        call(LOGIN, names, PLAIN);
        call(LOGIN, names, PLAIN);
        call(LOGIN, names, PLAIN + "x");
        List<CallRecord> calls = finish().calls();
        assertThat(calls.get(1).arguments()).isEqualTo(calls.get(0).arguments());
        assertThat(calls.get(1).argumentValues()).isEqualTo(calls.get(0).argumentValues());
        assertThat(calls.get(2).arguments()).isNotEqualTo(calls.get(0).arguments());
        assertThat(calls.get(2).argumentValues()).isNotEqualTo(calls.get(0).argumentValues());
        // 起動し直せば変わるので、印を控えておいて、後から値を探すことはできない。
        recorder = new CallRecorder();
        recording = recorder.start("POST /");
        call(LOGIN, names, PLAIN);
        assertThat(only().arguments()).isNotEqualTo(calls.get(0).arguments());
    }

    @ParameterizedTest
    @ValueSource(strings = { "password", "passwordHash", "PASSWORD_HASH", "new-password", "userPasswd", "pwd", "clientSecret" })
    void 名前は大文字と小文字や区切りによらず含んでいればよい(String name) {
        call(LOGIN, new String[] { name }, PLAIN);
        assertThat(only().arguments().getFirst()).matches(MARK);
    }

    static Stream<Object> secrets() {
        StringBuilder builder = new StringBuilder();
        builder.append(PLAIN);
        return Stream.of(PLAIN, builder, PLAIN.toCharArray(), PLAIN.getBytes(StandardCharsets.UTF_8),
                1234, 5678L, LocalDate.of(2026, 1, 2), new HashedPassword(PLAIN), new Email(PLAIN));
    }

    @ParameterizedTest
    @MethodSource("secrets")
    void 名前が当てはまれば文字列でなくても隠す(Object value) {
        call(LOGIN, new String[] { "password" }, value);
        result(LOGIN, Map.of("password", value));
        List<CallRecord> calls = finish().calls();
        assertThat(calls.get(0).arguments().getFirst()).matches(MARK);
        assertSecret(calls.get(0).argumentValues().getFirst());
        assertThat(text(calls.get(1))).matches("\\{\"password\"=" + MARK + "\\}");
    }

    @Test
    void 値がないことと真偽値と列挙型は隠さない() {
        call(LOGIN, new String[] { "password", "password2", "password3", "password4", "password5" }, null, "", 0, false,
                Status.EXPIRED);
        assertThat(only().arguments()).containsExactly("null", "\"\"", "0", "false", "EXPIRED");
    }

    @Test
    void オブジェクトの項目の名前で見分ける() {
        User user = new User(7, "a@example.com", PLAIN, Status.EXPIRED, true);
        call(LOGIN, new String[] { "command" }, new Login("a@example.com", PLAIN));
        result(LOGIN, Optional.of(user));
        List<CallRecord> calls = finish().calls();
        assertThat(calls.get(0).arguments().getFirst())
                .matches("SecretMaskTest\\$Login|Login\\{email=\"a@example.com\", password=" + MARK + "\\}");
        assertThat(((Fields) calls.get(0).argumentValues().getFirst()).values()).containsEntry("email",
                new Scalar(String.class, "a@example.com")).satisfies(values -> assertSecret(values.get("password")));
        assertThat(text(calls.get(1))).matches("Optional\\[User\\{id=7, email=\"a@example.com\", passwordHash=" + MARK
                + ", passwordStatus=EXPIRED, passwordExpired=true\\}\\]");
        assertThat(calls.get(1).snapshot()).isInstanceOfSatisfying(ValueSnapshot.OptionalValue.class, optional ->
                assertThat(optional.content()).isInstanceOfSatisfying(Fields.class, fields -> {
                    assertThat(fields.values()).containsEntry("id", new Scalar(Long.class, "7"));
                    assertSecret(fields.values().get("passwordHash"));
                }));
    }

    @Test
    void 名前から分からなければメソッドやクラスの名前で見分けて文字列を隠す() {
        call(ENCODE, new String[] { "raw", "userName", "strength" }, PLAIN, "bob", 10);
        call(ENCODE, null, PLAIN, 10);
        call(new CallTarget("a.UserRepository", "updatePassword(long,String)"), new String[] { "id", "next" }, 1L, PLAIN);
        result(ENCODE, PLAIN);
        result(ENCODE, 10);
        result(ENCODE, Optional.of(PLAIN));
        result(ENCODE, List.of(PLAIN));
        List<CallRecord> calls = finish().calls();
        assertThat(calls.get(0).arguments().getFirst()).matches(MARK);
        assertThat(calls.get(0).arguments().subList(1, 3)).containsExactly("\"bob\"", "10");
        assertThat(calls.get(1).arguments().getFirst()).matches(MARK);
        assertThat(calls.get(2).arguments().getFirst()).isEqualTo("1");
        assertThat(calls.get(2).arguments().getLast()).matches(MARK);
        assertThat(text(calls.get(3))).matches(MARK);
        assertSecret(calls.get(3).snapshot());
        assertThat(text(calls.get(4))).isEqualTo("10");
        assertThat(text(calls.get(5))).matches("Optional\\[" + MARK + "\\]");
        assertThat(text(calls.get(6))).matches("\\[" + MARK + "\\]");
    }

    record Origin(String address, String traceId) {
    }

    record PasswordChanged(long userId, String sourceIp, String traceId, String detail) {
    }

    @Test
    void 引数の中に秘密の値があると分かればほかの引数は隠さない() {
        CallTarget change = new CallTarget("a.UserService", "changePassword()");
        call(change, new String[] { "command", "origin" }, new Login("a@example.com", PLAIN), new Origin("127.0.0.1", "t1"));
        call(change, new String[] { "command", "origin" }, new Email("next"), new Origin("127.0.0.1", "t1"));
        result(LOGIN, new PasswordChanged(1, "127.0.0.1", "t1", PLAIN));
        List<CallRecord> calls = finish().calls();
        assertThat(calls.get(0).arguments().get(1)).isEqualTo("Origin{address=\"127.0.0.1\", traceId=\"t1\"}");
        assertThat(calls.get(1).arguments().get(0)).matches(MARK);
        assertThat(calls.get(1).arguments().get(1)).matches("Origin\\{address=" + MARK + ", traceId=\"t1\"\\}");
        assertThat(text(calls.get(2))).matches("PasswordChanged\\{userId=1, sourceIp=\"127.0.0.1\", traceId=\"t1\", detail="
                + MARK + "\\}");
    }

    /** {@code resetPassword(email, newPassword)} のメールアドレスは、リクエストを見分けるのに要る。 */
    @Test
    void 名前から分かる引数があればメソッドの名前では見分けない() {
        call(new CallTarget("a.UserService", "resetPassword()"), new String[] { "key", "newPassword" }, "k-1", PLAIN);
        assertThat(only().arguments().getFirst()).isEqualTo("\"k-1\"");
    }

    @Test
    void 型の名前で見分けて包んだ型は全体を隠す() {
        call(LOGIN, new String[] { "command" }, new Change(3, new HashedPassword(PLAIN), new HashedPassword(PLAIN)));
        result(LOGIN, new PasswordHistory(1, "bob", PLAIN, LocalDate.of(2026, 1, 2)));
        result(LOGIN, new HashedPassword(PLAIN));
        List<CallRecord> calls = finish().calls();
        assertThat(calls.get(0).arguments().getFirst()).matches("Change\\{userId=3, before=" + MARK + ", after=" + MARK + "\\}");
        assertSecret(((Fields) calls.get(0).argumentValues().getFirst()).values().get("after"));
        assertThat(text(calls.get(1)))
                .matches("PasswordHistory\\{id=1, userName=\"bob\", digest=" + MARK + ", since=2026-01-02\\}");
        assertThat(text(calls.get(2))).matches(MARK);
        assertSecret(calls.get(2).snapshot());
    }

    @Test
    void 隠す項目のオブジェクトと並びの中身も残さない() {
        result(LOGIN, new Account("bob", new Credential(5, PLAIN, "a@example.com"), List.of(PLAIN, "x")));
        CallRecord call = only();
        Map<String, ValueSnapshot> values = ((Fields) Objects.requireNonNull(call.snapshot())).values();
        assertThat(((Fields) Objects.requireNonNull(values.get("secret"))).values())
                .containsEntry("id", new Scalar(Integer.class, "5"))
                .containsEntry("email", new Scalar(String.class, "a@example.com"))
                .satisfies(secret -> assertSecret(secret.get("value")));
        // 要素を減らした並びを、元の並びと取り違えないようにする。
        assertThat(values.get("oldPasswords")).isInstanceOfSatisfying(Omitted.class, omitted -> {
            assertThat(omitted.isSecret()).isTrue();
            assertThat(omitted.mark()).isNull();
        });
    }

    static Stream<String> encoded() {
        return Stream.of(BCRYPT, "{bcrypt}" + BCRYPT, "{noop}" + PLAIN,
                "$argon2id$v=19$m=16384,t=2,p=1$c29tZXNhbHQ$" + PLAIN.repeat(4),
                "{pbkdf2@SpringSecurity_v5_8}" + PLAIN, "$6$rounds=5000$saltsalt$" + PLAIN.repeat(4),
                "eyJhbGciOiJIUzI1NiJ9.eyJzdWIiOiIyIn0." + PLAIN);
    }

    @ParameterizedTest
    @MethodSource("encoded")
    void ハッシュ値と署名付きのトークンは名前によらず形で見分ける(String hash) {
        call(LOGIN, new String[] { "value" }, hash);
        result(LOGIN, List.of(Map.of("a", hash)));
        recording.fail(new IllegalStateException("行を登録できません: (1, 'bob', '" + hash + "', 0)"));
        RequestRecord record = finish();
        assertThat(record.toString()).doesNotContain(hash);
        assertThat(record.calls().get(0).arguments().getFirst()).matches(MARK);
        assertThat(record.exception()).isNotNull();
        assertThat(record.exception().message()).matches("行を登録できません: \\(1, 'bob', '" + MARK + "', 0\\)");
    }

    /** 写しに残る長さの終わりまで調べる。 */
    @Test
    void 長い文字列の終わりにあるハッシュ値も隠す() {
        String text = "a".repeat(10_000 - BCRYPT.length() - 1) + " " + BCRYPT;
        result(LOGIN, List.of(text));
        result(LOGIN, List.of("a" + text));
        List<CallRecord> calls = finish().calls();
        assertThat(calls.get(0).snapshot()).isInstanceOfSatisfying(Omitted.class,
                omitted -> assertThat(omitted.isSecret()).isTrue());
        assertThat(calls.get(1).snapshot()).as("長すぎるので、もとから残らない").isInstanceOfSatisfying(Omitted.class,
                omitted -> assertThat(omitted.isSecret()).isFalse());
    }

    @ParameterizedTest
    @ValueSource(strings = { "$100", "{id}", "{bcrypt}", "a{b}c", "$2a$", "eyJhbGciOiJIUzI1NiJ9", "https://example.com/{noop}/a b" })
    void ハッシュ値でない文字列は隠さない(String value) {
        call(LOGIN, new String[] { "value" }, value.replace("/a b", ""));
        assertThat(only().arguments().getFirst()).startsWith("\"");
    }

    @Test
    void 呼出しの投げた例外の項目とメッセージも隠す() {
        CallRecording call = recording.start(LOGIN, "", false, false, null, new Object[0]);
        assertThat(call).isNotNull();
        call.threw(new RejectedException("だめ " + BCRYPT, PLAIN));
        CallRecord record = only();
        assertThat(record.exception()).isNotNull();
        assertThat(record.exception().message()).matches("だめ " + MARK);
        assertSecret(((Fields) Objects.requireNonNull(record.snapshot())).values().get("password"));
    }

    static class RejectedException extends RuntimeException {

        private static final long serialVersionUID = 1L;

        @SuppressWarnings("unused") // 記録が直に読む。
        private final String password;

        RejectedException(String message, String password) {
            super(message);
            this.password = password;
        }
    }

    @Test
    void クエリの値も名前で見分ける() {
        recording = recorder.start("GET /login?user=bob&password=" + PLAIN + "&new_password=" + PLAIN + "&next=/password=a");
        call(LOGIN, null);
        assertThat(finish().request())
                .matches("GET /login\\?user=bob&password=(" + MARK + ")&new_password=\\1&next=/password=a");
    }

    /** パスワードの違うログインは、違うリクエストとして見分けられる。 */
    @Test
    void 隠した値もリクエストを見分ける手がかりにする() {
        String[] names = { "command" };
        call(LOGIN, names, new Login("a@example.com", PLAIN));
        RequestInputs base = finish().inputs();
        call(LOGIN, names, new Login("a@example.com", PLAIN));
        assertThat(finish().inputs()).isEqualTo(base);
        call(LOGIN, names, new Login("a@example.com", PLAIN + "x"));
        assertThat(finish().inputs().distanceFrom(base)).isEqualTo(new RequestInputs.Distance(1, 0));
        assertThat(base.values()).hasSize(2);
        assertThat(base.changing()).isEmpty();
        call(LOGIN, new String[] { "password" }, PLAIN);
        assertThat(finish().inputs().values()).hasSize(1);
    }

    /** 同じパスワードでも、ハッシュ値は計算するたびに変わる。 */
    @Test
    void 隠した値だけの違いは毎回変わる値の違いとみなす() {
        Map<Integer, String> hashes = Map.of(1, PLAIN, 2, PLAIN + "x");
        hashes.forEach((_, hash) -> result(LOGIN, new User(7, "a@example.com", hash, Status.EXPIRED, true)));
        List<CallRecord> calls = finish().calls();
        ValueSnapshot base = Objects.requireNonNull(calls.get(0).snapshot());
        ValueSnapshot target = Objects.requireNonNull(calls.get(1).snapshot());
        assertThat(calls.get(0).result()).isNotEqualTo(calls.get(1).result());
        assertThat(ValueDifferences.of(base, target).isOnlyVolatile()).isTrue();
        assertThat(ValueDifferences.of(new Omitted("写せません"), new Omitted("Stream")).isOnlyVolatile()).isFalse();
    }

    @Test
    void 名前を設定しなければ何も隠さない() {
        recorder = new CallRecorder(new SecretMask(List.of()));
        recording = recorder.start("GET /?password=a");
        call(ENCODE, new String[] { "password" }, BCRYPT);
        recorder.finish(recording, 200);
        RequestRecord record = recorder.records().getFirst();
        assertThat(record.request()).endsWith("?password=a");
        assertThat(record.calls().getFirst().arguments()).containsExactly("\"" + BCRYPT + "\"");
    }

    @Test
    void 設定した名前だけで見分ける() {
        recorder = new CallRecorder(new SecretMask(List.of("access-token")));
        recording = recorder.start("GET /");
        call(LOGIN, new String[] { "accessToken", "password" }, PLAIN, "p");
        assertThat(only().arguments().getLast()).isEqualTo("\"p\"");
        for (String name : Arrays.asList("", " ", "_")) {
            assertThatIllegalArgumentException().isThrownBy(() -> new SecretMask(List.of("password", name)));
        }
    }
}
