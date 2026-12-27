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

package cherry.sidedoor.integration;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.List;

import org.hibernate.SessionFactory;
import org.hibernate.stat.Statistics;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.test.context.TestPropertySource;
import org.springframework.transaction.UnexpectedRollbackException;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import cherry.sidedoor.integration.ApiClient.Response;
import cherry.sidedoor.integration.app.domain.Customer;
import cherry.sidedoor.integration.app.domain.CustomerJdbcRepository;
import cherry.sidedoor.integration.app.domain.CustomerRepository;
import cherry.sidedoor.integration.app.domain.PurchaseOrderRepository;
import cherry.sidedoor.integration.app.service.CustomerImportService;
import cherry.sidedoor.integration.app.service.CredentialService;
import cherry.sidedoor.integration.app.service.CustomerService;
import cherry.sidedoor.integration.app.service.EnrollmentService;
import cherry.sidedoor.record.CallRecord;
import cherry.sidedoor.record.CallRecorder;
import cherry.sidedoor.record.CallRecording;
import cherry.sidedoor.record.CallTarget;
import cherry.sidedoor.record.RequestRecording;
import jakarta.persistence.EntityManagerFactory;
import tools.jackson.databind.JsonNode;

/** アプリ自身の口への同じ要求を2回記録して比べ、1回目だけ成功する理由を探す。 */
class CallRecordingTest {

    private static final String LINES = "[{\"productCode\": \"A1\", \"quantity\": 1}]";

    @Import(RollbackStubTest.ApiSecurityConfiguration.class)
    abstract static class RecordingTest extends AppTest {

        ApiClient user;

        @BeforeEach
        void startRecording(@LocalServerPort int port) {
            user = new ApiClient(port, "Authorization", "Basic "
                    + Base64.getEncoder().encodeToString("user:password".getBytes(StandardCharsets.UTF_8)));
            client.send("DELETE", "/sidedoor/v1/records", null);
            enable(true);
        }

        /** 同じ構成のほかのテストが、ApplicationContext を使い回すため。 */
        @AfterEach
        void stopRecording() {
            enable(false);
        }

        void enable(boolean enabled) {
            assertThat(client.send("PUT", "/sidedoor/v1/recording", "{\"enabled\": " + enabled + "}").status())
                    .isEqualTo(200);
        }

        /** 記録は、応答を受け取った少し後に終わることがあるので、そろうまで待つ。新しい順に返す。 */
        List<JsonNode> records(int count) {
            Instant deadline = Instant.now().plus(Duration.ofSeconds(10));
            while (true) {
                List<JsonNode> records = client.get("/sidedoor/v1/records").json().get("records").valueStream()
                        .toList();
                if (records.size() >= count || Instant.now().isAfter(deadline)) {
                    assertThat(records).hasSize(count);
                    return records;
                }
                Thread.onSpinWait();
            }
        }

        JsonNode calls(JsonNode record) {
            return client.get("/sidedoor/v1/record?id=" + record.get("id").longValue()).json().get("calls");
        }

        /** 同じ要求を2回送り、1回目は成功して2回目は失敗することを確かめて、比べる。 */
        JsonNode compareTwice(String path, String json) {
            assertThat(user.send("POST", path, json).status()).isEqualTo(200);
            long base = records(1).getFirst().get("id").longValue();
            assertThat(user.send("POST", path, json).status()).isEqualTo(500);
            JsonNode target = records(2).getFirst();
            assertThat(target.get("request").stringValue()).isEqualTo("POST " + path);
            assertThat(target.get("status").intValue()).isEqualTo(500);
            Response response = client
                    .get("/sidedoor/v1/comparison?base=" + base + "&target=" + target.get("id").longValue());
            assertThat(response.status()).as(response.body()).isEqualTo(200);
            return response.json();
        }

        /** 要求を1つ送り、応答のステータスを確かめて、その記録の一覧の項目を返す。 */
        JsonNode recorded(String path, int status) {
            client.send("DELETE", "/sidedoor/v1/records", null);
            assertThat(user.send("POST", path, null).status()).isEqualTo(status);
            return records(1).getFirst();
        }

        /** 更新が残らない成功の印の付いた呼出しを、一覧の印と食い違わないことを確かめて返す。 */
        List<String> rolledBack(JsonNode record) {
            List<String> names = calls(record).valueStream().filter(call -> call.has("rolledBack")).map(call -> {
                assertThat(call.get("rolledBack").booleanValue()).isTrue();
                assertThat(call.get("outcome").stringValue()).isEqualTo("RETURNED");
                return call.get("className").stringValue().replaceFirst(".*\\.", "") + "."
                        + call.get("method").stringValue().replaceFirst("\\(.*", "");
            }).toList();
            assertThat(record.has("rolledBack")).as(record.toString()).isEqualTo(!names.isEmpty());
            if (!names.isEmpty()) {
                assertThat(record.get("rolledBack").booleanValue()).isTrue();
            }
            return names;
        }

        /** 記録した呼出しと同じ結果になるスクリプトを作る。登録はしない。 */
        JsonNode recordScript(JsonNode record, JsonNode call) {
            Response response = client.get("/sidedoor/v1/record-script?id=" + record.get("id").longValue() + "&call="
                    + call.get("index").intValue());
            assertThat(response.status()).as(response.body()).isEqualTo(200);
            return response.json();
        }

        static List<String> kinds(JsonNode comparison) {
            return comparison.get("differences").valueStream().map(each -> each.get("kind").stringValue()).toList();
        }

        /** 最も見込みのある候補の、1回目の呼出し。 */
        static JsonNode suggested(JsonNode comparison) {
            return comparison.get("differences").get(comparison.get("suggested").intValue()).get("base");
        }

        static void assertTarget(JsonNode call, Class<?> type, String method) {
            assertThat(call.get("className").stringValue()).isEqualTo(type.getName());
            assertThat(call.get("method").stringValue()).isEqualTo(method);
        }

        /** トランザクションが中で始まるメソッドだけが、更新を取り消す場所になる。 */
        static void assertRollbackPoint(JsonNode comparison, Class<?> type, String method) {
            assertThat(comparison.get("rollbackPoints")).hasSize(1);
            JsonNode point = comparison.at("/rollbackPoints/0");
            assertTarget(point, type, method);
            assertThat(point.get("warnings").toString()).contains("確定をきっかけに動く処理");
        }

        /** 記録や比較の応答に現れた名前のまま、スタブを登録する。 */
        void putStub(JsonNode target, String script) {
            assertThat(client.putStub(target.get("className").stringValue(), target.get("method").stringValue(),
                    script).status()).isEqualTo(200);
        }
    }

    @Nested
    @TestPropertySource(properties = "spring.jpa.properties.hibernate.generate_statistics=true")
    class 順を指定しないとき extends RecordingTest {

        /** 識別子をシーケンスで採番するので、重複キーの例外は、どの呼出しでもなく、トランザクションの確定時に起きる。 */
        @Test
        void 確定時に失敗したときは更新を取り消すスタブを登録する場所を示す() {
            JsonNode comparison = compareTwice("/api/customers/bob", null);
            assertThat(kinds(comparison)).as(comparison.toString()).containsExactly("VALUE", "VALUE");
            assertThat(comparison.get("outsideCalls").booleanValue()).isTrue();
            assertThat(comparison.get("rollbackPoints")).hasSize(1);
            JsonNode point = comparison.get("rollbackPoints").get(0);
            assertTarget(point, CustomerService.class, "register(java.lang.String)");

            putStub(point, RollbackStubTest.ROLLBACK);
            for (int i = 0; i < 3; i++) {
                assertThat(user.send("POST", "/api/customers/carol", null).status()).isEqualTo(200);
                assertThat(customers.findByName("carol")).isEmpty();
            }
            // 更新は取り消しても、結果は差し替えていない。
            assertThat(records(5).subList(0, 3)).allSatisfy(record -> {
                assertThat(record.get("stubbed").booleanValue()).isTrue();
                assertThat(record.get("replaced").booleanValue()).isFalse();
                assertThat(calls(record).get(0).get("replaced").booleanValue()).isFalse();
            });
        }

        /** 顧客、商品、注文を、JPA で読み書きする処理。 */
        @Test
        void 成功した記録をまとめてスタブにすれば何度でも成功しデータベースは変わらない() {
            JsonNode comparison = compareTwice("/api/customers/bob/orders/first", LINES);
            List<JsonNode> stubs = client.get("/sidedoor/v1/replay?base=" + comparison.get("base").longValue() + "&target="
                    + comparison.get("target").longValue()).json().get("stubs").valueStream()
                    .filter(stub -> stub.get("recommended").booleanValue()).toList();
            assertThat(stubs).extracting(stub -> stub.get("method").stringValue()).contains(
                    "findByCustomerNameOrderById(java.lang.String)", "save(java.lang.Object)");
            stubs.forEach(stub -> assertThat(client.putStub(stub.get("className").stringValue(),
                    stub.get("method").stringValue(), stub.get("script").stringValue()).status()).isEqualTo(200));
            long count = orders.count();
            for (int i = 0; i < 3; i++) {
                assertThat(user.send("POST", "/api/customers/bob/orders/first", LINES).body()).isEqualTo("1");
            }
            assertThat(orders.count()).isEqualTo(count);
        }

        @Test
        void 確定時の例外は記録に残る() {
            compareTwice("/api/customers/bob", null);
            JsonNode exception = records(2).getFirst().get("exception");
            assertThat(exception.get("type").stringValue())
                    .isEqualTo("org.springframework.dao.DataIntegrityViolationException");
        }

        @Test
        void 内側で例外になるメソッドを候補として示しその名前でスタブを登録すると効く() {
            JsonNode comparison = compareTwice("/api/customers/bob/jdbc", null);
            assertThat(kinds(comparison)).containsExactly("EXCEPTION", "EXCEPTION");
            assertThat(comparison.has("outsideCalls")).isFalse();
            assertThat(comparison.at("/differences/0/target/exception/type").stringValue())
                    .isEqualTo(DuplicateKeyException.class.getName());
            JsonNode suggested = suggested(comparison);
            assertTarget(suggested, CustomerJdbcRepository.class, "insert(java.lang.String,java.time.LocalDate)");

            putStub(suggested, "1");
            assertThat(user.send("POST", "/api/customers/bob/jdbc", null).body()).isEqualTo("1");
        }

        @Test
        void 検索の結果が変わるメソッドを候補として示しその名前でスタブを登録すると効く() {
            JsonNode comparison = compareTwice("/api/customers/bob/orders/first", LINES);
            assertThat(kinds(comparison)).first().isEqualTo("PRESENCE");
            assertThat(comparison.at("/differences/0/base/result").stringValue()).isEqualTo("[]");
            assertThat(comparison.at("/differences/0/target/result").stringValue())
                    .matches("\\[PurchaseOrder\\{id=\\d+, customer=Customer\\(プロキシ\\),"
                            + " product=Product\\(プロキシ\\), quantity=1}]");
            JsonNode suggested = suggested(comparison);
            assertTarget(suggested, PurchaseOrderRepository.class, "findByCustomerNameOrderById(java.lang.String)");

            putStub(suggested, "[]");
            assertThat(user.send("POST", "/api/customers/bob/orders/first", LINES).body()).isEqualTo("1");
        }

        /** 実装クラス(SimpleJpaRepository)ではなく、リポジトリのインタフェースで示す。 */
        @Test
        void リポジトリの継承したメソッドの名前とトランザクションを記録しその名前のスタブが効く() {
            assertThat(user.send("POST", "/api/customers/bob", null).status()).isEqualTo(200);
            JsonNode calls = calls(records(1).getFirst());
            assertThat(calls).hasSize(2).allSatisfy(call -> assertThat(call.get("transaction").stringValue())
                    .isEqualTo(CustomerService.class.getName() + ".register"));
            JsonNode save = calls.get(1);
            assertTarget(save, CustomerRepository.class, "save(java.lang.Object)");
            assertThat(save.get("depth").intValue()).isEqualTo(1);
            assertThat(save.at("/arguments/0").stringValue()).startsWith("Customer{id=null, name=\"bob\", since=");

            putStub(save, "({id: -1, name: 'stub'})");
            assertThat(user.send("POST", "/api/customers/bob", null).body()).isEqualTo("{\"id\":-1,\"name\":\"stub\"}");
            JsonNode stubbed = calls(records(2).getFirst()).get(1);
            assertThat(stubbed.get("stubbed").booleanValue()).isTrue();
            assertThat(stubbed.get("replaced").booleanValue()).isTrue();
        }

        /** 要求の間 EntityManager が開いている({@code spring.jpa.open-in-view})ので、触れれば読込みが起きてしまう。 */
        @Test
        void 記録しても遅延読込みの関連を読み込まずSQLも増えない(@Autowired EntityManagerFactory factory) {
            Statistics statistics = factory.unwrap(SessionFactory.class).getStatistics();
            enable(false);
            String unrecorded = statisticsOf(statistics);
            enable(true);
            assertThat(statisticsOf(statistics)).isEqualTo(unrecorded).isEqualTo("200 SQL:1 500 SQL:1");

            List<JsonNode> records = records(2);
            assertThat(calls(records.getLast()).get(1).get("result").stringValue()).matches(
                    "Optional\\[Customer\\{id=\\d+, name=\"alice\", since=2026-01-02, orders=PersistentBag}]");
            assertThat(calls(records.getFirst()).get(1).get("result").stringValue())
                    .contains("customer=Customer(プロキシ), product=Product(プロキシ), quantity=3}, PurchaseOrder{");
        }

        @Test
        void 記録からスクリプトを作りそのまま登録すると同じ要求が何度でも成功する() {
            JsonNode comparison = compareTwice("/api/customers/bob/orders/first", LINES);
            JsonNode script = recordScript(records(2).getLast(), suggested(comparison));
            assertThat(script.get("className").stringValue()).isEqualTo(PurchaseOrderRepository.class.getName());
            assertThat(script.get("method").stringValue()).isEqualTo("findByCustomerNameOrderById(java.lang.String)");
            assertThat(script.at("/forms/0/notes")).isEmpty();
            assertThat(script.at("/forms/0/script").stringValue())
                    .matches("(?s)// 記録 #\\d+ の .*\\n  if \\(arg0 === \"bob\"\\) return \\[]\\n.*");
            assertThat(script.at("/forms/1/script").stringValue()).matches("(?s)// 記録 #\\d+ の .*\\n\\[]");

            putStub(script, script.at("/forms/0/script").stringValue());
            for (int i = 0; i < 3; i++) {
                assertThat(user.send("POST", "/api/customers/bob/orders/first", LINES).body()).isEqualTo("1");
            }
        }

        @Test
        void エンティティの記録から作ったスクリプトは遅延読込みの関連を含まずSQLも増えない(@Autowired EntityManagerFactory factory) {
            assertThat(user.send("POST", "/api/customers/alice/orders", "[]").status()).isEqualTo(200);
            JsonNode record = records(1).getFirst();
            JsonNode find = calls(record).get(1);
            assertTarget(find, CustomerRepository.class, "findByName(java.lang.String)");

            Statistics statistics = factory.unwrap(SessionFactory.class).getStatistics();
            statistics.clear();
            JsonNode script = recordScript(record, find);
            assertThat(statistics.getPrepareStatementCount()).isZero();
            assertThat(script.at("/forms/0/notes").valueStream().map(JsonNode::stringValue))
                    .containsExactly("orders は含めていません(PersistentBag)");
            String comments = "// 記録 #\\d+ の findByName\\(String\\) と同じ結果にする\\n"
                    + "// 注意: orders は含めていません\\(PersistentBag\\)\\n";
            String customer = "\\{id: \\d+, name: \"alice\", since: \"2026-01-02\"}";
            assertThat(script.at("/forms/0/script").stringValue()).matches(comments + "const recorded = \\(\\) => \\{\\n"
                    + "  if \\(arg0 === \"alice\"\\) return " + customer + "\\n  return proceed\\(\\) .*\\n}\\nrecorded\\(\\)");
            assertThat(script.at("/forms/1/script").stringValue()).matches(comments + "\\(" + customer + "\\)");

            putStub(script, script.at("/forms/0/script").stringValue());
            assertThat(user.send("POST", "/api/customers/alice/orders", "[]").status()).isEqualTo(200);
        }

        /** 登録する前のエンティティには、識別子がない。登録日は、リクエストの内容ではない。 */
        @Test
        void エンティティの引数は中の値で見分けるので作ったスクリプトを残しても別の顧客は登録される() {
            assertThat(user.send("POST", "/api/customers/bob", null).status()).isEqualTo(200);
            JsonNode record = records(1).getFirst();
            JsonNode save = calls(record).get(1);
            assertTarget(save, CustomerRepository.class, "save(java.lang.Object)");
            JsonNode script = recordScript(record, save);
            assertThat(script.at("/forms/0/form").stringValue()).isEqualTo("CONDITIONAL");
            assertThat(script.at("/forms/0/script").stringValue()).contains("// arg0 は、name で見分けています\n",
                    "  if (arg0?.getName?.() === \"bob\") return {id: ");
            // 識別子は、登録するときに引数のエンティティに入る。
            for (int form = 0; form < 2; form++) {
                assertThat(script.at("/forms/" + form + "/notes").valueStream().map(JsonNode::stringValue))
                        .containsExactly("arg0 の id は、元の処理が書き換えますが、このスタブでは書き換えません",
                                "orders は含めていません(PersistentBag)");
            }

            putStub(script, script.at("/forms/0/script").stringValue());
            assertThat(user.send("POST", "/api/customers/bob", null).status()).isEqualTo(200);
            assertThat(user.send("POST", "/api/customers/carol", null).status()).isEqualTo(200);
            assertThat(customers.findAll()).extracting(Customer::getName).containsExactlyInAnyOrder("alice", "bob",
                    "carol");
        }

        /** 登録日は、処理した日になるので、条件にすると、翌日から効かなくなる。 */
        @Test
        void 処理した日を受け取る呼出しは日付によらず名前で見分ける() {
            assertThat(user.send("POST", "/api/customers/bob/jdbc", null).status()).isEqualTo(200);
            JsonNode record = records(1).getFirst();
            JsonNode insert = calls(record).get(1);
            assertTarget(insert, CustomerJdbcRepository.class, "insert(java.lang.String,java.time.LocalDate)");
            JsonNode form = recordScript(record, insert).at("/forms/0");
            assertThat(form.get("name").stringValue()).isEqualTo("bob");
            assertThat(form.get("script").stringValue()).contains(
                    "// arg1 は、日付や日時で、リクエストの内容に同じ値がないので、条件に含めていません\n", "  if (arg0 === \"bob\") return 1\n");
        }

        /** 遅延読込みの関連は、多くのエンティティがいつも持つ。それだけで、比べられないことにはしない。 */
        @Test
        void エンティティの遅延読込みの関連があっても比べられなかったことにしない() {
            String path = "/api/customers/alice/orders";
            for (int i = 0; i < 2; i++) {
                assertThat(user.send("POST", path, "[]").status()).isEqualTo(200);
            }
            List<JsonNode> records = records(2);
            assertThat(calls(records.getFirst()).toString()).contains("orders=PersistentBag");
            JsonNode comparison = client.get("/sidedoor/v1/comparison?base=" + records.getLast().get("id").longValue()
                    + "&target=" + records.getFirst().get("id").longValue()).json();
            assertThat(comparison.has("uncompared")).as(comparison.toString()).isFalse();
        }

        @Test
        void 例外の記録から作ったスクリプトは初めての名前でも同じ型の例外になる() {
            JsonNode comparison = compareTwice("/api/customers/bob/jdbc", null);
            JsonNode target = recordScript(records(2).getFirst(), comparison.at("/differences/0/target"));
            // 記録にない名前にも効くよう、引数によらず返す形を使う。
            JsonNode script = target.at("/forms/1");
            assertThat(script.get("notes").valueStream().map(JsonNode::stringValue)).containsExactly(
                    "例外の cause の型が違います(JdbcSQLIntegrityConstraintViolationException → null)");
            assertThat(script.get("script").stringValue()).matches("(?s)// 記録 #\\d+ の insert\\(String,LocalDate\\) と同じ結果にする\\n"
                    + "// 注意: [^\\n]*\\n"
                    + "throw new \\(Java\\.type\\(\"org\\.springframework\\.dao\\.DuplicateKeyException\"\\)\\)\\(\".*\"\\)");

            putStub(target, script.get("script").stringValue());
            assertThat(user.send("POST", "/api/customers/newname/jdbc", null).status()).isEqualTo(500);
            JsonNode exception = records(3).getFirst().get("exception");
            assertThat(exception.get("type").stringValue()).isEqualTo(DuplicateKeyException.class.getName());
        }

        /** 引数の名前は、コンパイル時の -parameters で残したものを使う。 */
        @Test
        void パスワードとそのハッシュ値はどの応答にも残らない() {
            String path = "/api/credentials?currentPassword=open-sesame";
            String json = "{\"customerName\": \"bob\", \"newPassword\": \"close-sesame\"}";
            assertThat(user.send("POST", path, json).status()).isEqualTo(200);
            JsonNode record = records(1).getFirst();
            JsonNode call = calls(record).get(0);
            assertTarget(call, CredentialService.class, "change(%s,java.lang.String)".formatted(CredentialService.Change.class.getName()));
            String mark = "\\*\\*\\*\\([0-9a-f]{6}\\)";
            assertThat(record.get("request").stringValue()).matches("POST /api/credentials\\?currentPassword=" + mark);
            assertThat(call.at("/arguments/0").stringValue()).matches("Change\\{customerName=\"bob\", newPassword=" + mark + "\\}");
            assertThat(call.at("/arguments/1").stringValue()).matches(mark);
            assertThat(call.get("result").stringValue()).matches("Credential\\{customerName=\"bob\", encoded=" + mark + "\\}");
            JsonNode script = recordScript(record, call);
            assertThat(script.at("/forms/0/script").stringValue()).contains("arg0?.customerName?.() === \"bob\"");
            assertThat(script.at("/forms/0/notes").toString()).contains("encoded は含めていません", "sidedoor.recording.mask");
            assertThat(client.get("/sidedoor/v1/records").body() + client.get("/sidedoor/v1/record?id=" + record.get("id").longValue()).body()
                    + script).doesNotContain("sesame", "$2");

            assertThat(user.send("POST", path, json).status()).isEqualTo(200);
            assertThat(calls(records(2).getFirst()).get(0).get("arguments")).isEqualTo(call.get("arguments"));
        }

        @Test
        void 取消しのスタブを当てた成功には印を付け外した成功には付けない() {
            client.putStub(CustomerService.class, "register", RollbackStubTest.ROLLBACK);
            assertThat(rolledBack(recorded("/api/customers/bob", 200))).containsExactly("CustomerService.register");
            assertThat(customers.findByName("bob")).isEmpty();

            client.clearStubs();
            assertThat(rolledBack(recorded("/api/customers/bob", 200))).isEmpty();
            assertThat(customers.findByName("bob")).isPresent();
        }

        /** 取消しになっていても、例外で終わった呼出しには付けない。 */
        @Test
        void 失敗した呼出しには取消しの印を付けない() {
            JsonNode thrown = recorded("/api/customers/alice/jdbc", 500);
            assertThat(calls(thrown)).extracting(call -> call.get("outcome").stringValue())
                    .containsExactly("THREW", "THREW");
            assertThat(rolledBack(thrown)).isEmpty();

            client.putStub(CustomerService.class, "register", RollbackStubTest.ROLLBACK
                    + "\nthrow new (Java.type('java.lang.IllegalStateException'))('x')");
            JsonNode cancelled = recorded("/api/customers/bob", 500);
            assertThat(calls(cancelled).get(0).get("outcome").stringValue()).isEqualTo("THREW");
            assertThat(rolledBack(cancelled)).isEmpty();

            // 確定時の失敗は、戻った時点では取消しになっていない。
            client.clearStubs();
            JsonNode uncommitted = recorded("/api/customers/alice", 500);
            assertThat(calls(uncommitted).get(0).get("outcome").stringValue()).isEqualTo("RETURNED");
            assertThat(rolledBack(uncommitted)).isEmpty();
        }

        @Test
        void アプリ自身が取消しにした成功にも印を付ける() {
            JsonNode record = recorded("/api/customers/bob/trial", 200);
            assertThat(record.has("stubbed")).isFalse();
            assertThat(rolledBack(record)).containsExactly("CustomerService.tryRegister");
            assertThat(customers.findByName("bob")).isEmpty();
        }

        /** 外側のメソッドは正常に戻るが、その確定に失敗する。 */
        @Test
        void 参加した内側の処理が取消しにすればトランザクションを始めた外側の呼出しに印を付ける() {
            JsonNode record = recorded("/api/customers/bob/enrollment/together", 500);
            assertThat(record.at("/exception/type").stringValue())
                    .isEqualTo(UnexpectedRollbackException.class.getName());
            assertThat(rolledBack(record)).containsExactly("EnrollmentService.enrollTogether");

            client.putStub(CustomerService.class, "register", RollbackStubTest.ROLLBACK_WITH_TEMPLATE);
            assertThat(rolledBack(recorded("/api/customers/bob", 500))).as("TransactionTemplate で参加したとき")
                    .containsExactly("CustomerService.register");
            assertThat(customers.findByName("bob")).isEmpty();
        }

        @Test
        void 内側の別のトランザクションだけが取り消されれば外側の呼出しには印を付けない() {
            JsonNode record = recorded("/api/customers/bob/enrollment/separately", 200);
            assertThat(rolledBack(record)).containsExactly("CustomerService.tryRegisterSeparately");
            assertThat(calls(record)).extracting(call -> call.get("depth").intValue()).containsExactly(0, 1, 2, 1, 2);
            assertThat(customers.findByName("bob")).isPresent();
        }

        @Test
        void TransactionTemplateで始めたメソッドも取り消す場所になりスタブを当てれば何度でも成功する() {
            JsonNode comparison = compareTwice("/api/customers/bob/import", null);
            assertRollbackPoint(comparison, CustomerImportService.class, "importCustomer(java.lang.String)");
            JsonNode record = records(2).getLast();
            assertThat(calls(record)).extracting(call -> call.has("transactionInside")).containsExactly(true, false);
            assertThat(calls(record)).extracting(call -> call.has("transaction")).containsOnly(false);
            assertThat(rolledBack(record)).isEmpty();

            customers.deleteAll(customers.findAll().stream().filter(each -> each.getName().equals("bob")).toList());
            client.putStub(CustomerImportService.class, "importCustomer", RollbackStubTest.ROLLBACK_WITH_TEMPLATE);
            for (int i = 0; i < 2; i++) {
                assertThat(rolledBack(recorded("/api/customers/bob/import", 200)))
                        .containsExactly("CustomerImportService.importCustomer");
                assertThat(customers.findByName("bob")).isEmpty();
            }
        }

        @Test
        void 読み取り専用のトランザクションは取り消す場所にしない() {
            JsonNode comparison = compareTwice("/api/customers/bob/import/checked", null);
            assertRollbackPoint(comparison, CustomerImportService.class, "importCustomer(java.lang.String)");
            assertThat(calls(records(2).getLast())).filteredOn(call -> call.has("transactionInside"))
                    .extracting(call -> call.get("method").stringValue())
                    .containsExactly("canImport(java.lang.String)", "importCustomer(java.lang.String)");
        }

        @Test
        void アプリ自身がTransactionTemplateで取消しにした成功にも印を付ける() {
            assertThat(rolledBack(recorded("/api/customers/bob/import/trial", 200)))
                    .containsExactly("CustomerImportService.tryImportCustomer");
            assertThat(customers.findByName("bob")).isEmpty();
        }

        /** {@code SUPPORTS} では、トランザクションがなくても、その名前が付く。 */
        @Test
        void 取り消すトランザクションがなければ印を付けない() {
            JsonNode record = recorded("/api/customers/bob/trial/without-transaction", 200);
            assertThat(calls(record).get(0).get("transaction").stringValue())
                    .isEqualTo(CustomerService.class.getName() + ".tryRegisterWithoutTransaction");
            assertThat(rolledBack(record)).isEmpty();
            assertThat(customers.findByName("bob")).isPresent();
        }

        /** 顧客の注文に触れない要求と、注文の顧客と商品に触れない要求の、結果と SQL の数。 */
        private String statisticsOf(Statistics statistics) {
            statistics.clear();
            int found = user.send("POST", "/api/customers/alice/orders", "[]").status();
            long first = statistics.getPrepareStatementCount();
            statistics.clear();
            int rejected = user.send("POST", "/api/customers/alice/orders/first", "[]").status();
            return "%d SQL:%d %d SQL:%d".formatted(found, first, rejected, statistics.getPrepareStatementCount());
        }
    }

    /** スタブが、トランザクションの外(開始の前)で動く構成。 */
    @Nested
    @Import(AdviceOrderTest.FirstStubConfiguration.class)
    @TestPropertySource(properties = "spring.main.allow-bean-definition-overriding=true")
    class 最優先にしたとき extends RecordingTest {

        @Test
        void トランザクションを始める前に記録するので中の呼出しを記録していれば中で始まったとみなす() {
            JsonNode comparison = compareTwice("/api/customers/bob/enrollment/separately", null);
            assertRollbackPoint(comparison, EnrollmentService.class, "enrollSeparately(java.lang.String)");

            customers.deleteAll(customers.findAll().stream().filter(each -> each.getName().equals("bob")).toList());
            client.putStub(EnrollmentService.class, "enrollSeparately", RollbackStubTest.ROLLBACK_WITH_TEMPLATE);
            assertThat(rolledBack(recorded("/api/customers/bob/enrollment/separately", 200)))
                    .containsExactly("EnrollmentService.enrollSeparately");
            assertThat(customers.findByName("bob")).isEmpty();
        }

        /** この構成のアスペクトの範囲には、リポジトリがない。 */
        @Test
        void 中の呼出しを記録していなければトランザクションが始まったことも取消しも分からない() {
            JsonNode comparison = compareTwice("/api/customers/bob", null);
            assertThat(comparison.get("rollbackPoints")).isEmpty();
            assertThat(calls(records(2).getFirst()).get(0).has("transaction")).isFalse();
            // 確定時の例外が、サービスの呼出しの例外として見える。
            assertThat(kinds(comparison)).containsExactly("EXCEPTION");
            assertTarget(suggested(comparison), CustomerService.class, "register(java.lang.String)");

            client.putStub(CustomerService.class, "register", RollbackStubTest.ROLLBACK_WITH_TEMPLATE);
            assertThat(rolledBack(recorded("/api/customers/carol", 200))).isEmpty();
            assertThat(customers.findByName("carol")).isEmpty();
        }
    }

    /** トランザクションの名前は引数型を含まないので、オーバーロードしたメソッドでは同じになる。取消しになっているかは調べられない。 */
    @Test
    void 同じ名前のトランザクションの中の呼出しは始めたものとみなさない() {
        CallRecorder recorder = new CallRecorder();
        RequestRecording recording = recorder.start("POST /");
        TransactionSynchronizationManager.setCurrentTransactionName("a.Service.register");
        try {
            CallRecording outer = recording.start(new CallTarget("a.Service", "register(int)"), "a.Service.register",
                    false, false, null, new Object[0]);
            recording.start(new CallTarget("a.Service", "register(long)"), "a.Service.register", false, false,
                    null, new Object[0]).returned(1);
            recording.start(new CallTarget("a.Service", "find()"), "a.Service.find", false, false, null, new Object[0])
                    .returned(1);
            outer.returned(1);
        } finally {
            TransactionSynchronizationManager.setCurrentTransactionName(null);
        }
        recorder.finish(recording, 200);
        assertThat(recorder.records().getFirst().calls()).extracting(call -> call.transaction().starts())
                .containsExactly(true, false, false);
    }
}
