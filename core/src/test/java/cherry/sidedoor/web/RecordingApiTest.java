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

package cherry.sidedoor.web;

import static cherry.sidedoor.web.ApiClient.query;
import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.stream.IntStream;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.test.web.server.LocalServerPort;

import cherry.sidedoor.record.RequestRecord;
import cherry.sidedoor.web.ApiClient.Response;
import cherry.sidedoor.web.RecordedApplication.Endpoints;
import cherry.sidedoor.web.RecordedApplication.Gate;
import cherry.sidedoor.web.RecordedApplication.ItemService;
import cherry.sidedoor.web.RecordedApplication.Items;
import tools.jackson.databind.JsonNode;

/** 対象アプリへのリクエストごとの、呼出しの記録。 */
@SpringBootTest(classes = RecordedApplication.class, webEnvironment = WebEnvironment.RANDOM_PORT, properties = "server.servlet.context-path=/ctx")
@ExtendWith(OutputCaptureExtension.class)
class RecordingApiTest {

    private static final String SERVICE = ItemService.class.getName();

    private static final String ITEMS = Items.class.getName();

    @LocalServerPort
    private int port;

    private ApiClient client;

    private ApiClient app;

    @BeforeEach
    void setUp() {
        client = new ApiClient(port, "/ctx/sidedoor/v1");
        app = new ApiClient(port, "/ctx");
        client.delete("/stubs");
        enable(false);
        client.delete("/records");
    }

    private void enable(boolean enabled) {
        assertThat(client.put("/recording", "{\"enabled\": " + enabled + "}").body())
                .isEqualTo(state(enabled));
    }

    /** 人に見せる番号。 */
    private static long number(long id) {
        return RequestRecord.numberOf(id);
    }

    private static String state(boolean enabled) {
        return "{\"enabled\":" + enabled
                + ",\"masked\":[\"password\",\"passwd\",\"pwd\",\"passphrase\",\"secret\"]}";
    }

    /** 記録は、クライアントが応答を受け取った少し後に終わることがあるので、そろうまで待つ。 */
    private List<JsonNode> records(int count) {
        Instant deadline = Instant.now().plus(Duration.ofSeconds(10));
        while (true) {
            List<JsonNode> records = list();
            if (records.size() >= count || Instant.now().isAfter(deadline)) {
                assertThat(records).hasSize(count);
                return records;
            }
            Thread.onSpinWait();
        }
    }

    private List<JsonNode> list() {
        Response response = client.get("/records");
        assertThat(response.status()).as(response.body()).isEqualTo(200);
        return List.copyOf(response.json().get("records").valueStream().toList());
    }

    private JsonNode detail(JsonNode record) {
        Response response = client.get("/record?id=" + record.get("id").longValue());
        assertThat(response.status()).as(response.body()).isEqualTo(200);
        return response.json();
    }

    /** 1つだけ要求を送り、その記録を得る。 */
    private JsonNode recorded(String path) {
        enable(true);
        app.get(path);
        return detail(records(1).getFirst());
    }

    private static List<String> methods(JsonNode record) {
        return record.get("calls").valueStream()
                .map(call -> call.get("method").stringValue() + call.get("arguments")).toList();
    }

    private static void assertError(Response response, int status, String code) {
        assertThat(response.status()).as(response.body()).isEqualTo(status);
        assertThat(response.text("/code")).isEqualTo(code);
    }

    @Test
    void 既定では記録せず何も残らない() {
        assertThat(client.get("/recording").body()).isEqualTo(state(false));
        assertThat(app.get("/items/1").body()).isEqualTo("item1");
        // 記録しているリクエストが後に続けば、前のリクエストの処理も終わっている。
        enable(true);
        app.get("/items/2");
        assertThat(records(1).getFirst().get("request").stringValue()).isEqualTo("GET /ctx/items/2");
    }

    @Test
    void 記録の一覧と内容を返す() {
        enable(true);
        Instant before = Instant.now();
        assertThat(app.get("/items/1?a=b%20c&d=").body()).isEqualTo("item1");
        JsonNode record = records(1).getFirst();
        long id = record.get("id").longValue();
        String startedAt = record.get("startedAt").stringValue();
        assertThat(OffsetDateTime.parse(startedAt).toInstant()).isBetween(before.minusMillis(1), Instant.now());
        assertThat(startedAt).matches("\\d{4}-\\d\\d-\\d\\dT\\d\\d:\\d\\d:\\d\\d\\.\\d{3}(Z|[+-]\\d\\d:\\d\\d)");

        String summary = "\"id\":%d,\"startedAt\":\"%s\",\"request\":\"GET /ctx/items/1?a=b%%20c&d=\",\"status\":200,\"callCount\":2,"
                + "\"firstCall\":{\"className\":\"%s\",\"method\":\"load(int)\",\"arguments\":[\"1\"]}";
        summary = summary.formatted(id, startedAt, SERVICE);
        assertThat(client.get("/records").body()).isEqualTo("{\"records\":[{" + summary + "}]}");
        assertThat(client.get("/record?id=" + id).body()).isEqualTo("{" + summary + ",\"calls\":["
                + "{\"index\":0,\"depth\":0,\"className\":\"" + SERVICE + "\",\"method\":\"load(int)\","
                + "\"arguments\":[\"1\"],\"outcome\":\"RETURNED\",\"result\":\"\\\"item1\\\"\"},"
                + "{\"index\":1,\"depth\":1,\"className\":\"" + ITEMS + "\",\"method\":\"find(int)\","
                + "\"arguments\":[\"1\"],\"outcome\":\"RETURNED\",\"result\":\"Optional[\\\"item1\\\"]\"}]}");
    }

    @Test
    void 記録した呼出しと同じ結果になるスクリプトを返す() {
        long id = recorded("/items/1").get("id").longValue();
        Response response = client.get("/record-script?id=" + id + "&call=1");
        assertThat(response.status()).as(response.body()).isEqualTo(200);
        String title = "// 記録 #" + number(id) + " の find(int) と同じ結果にする\\n";
        assertThat(response.body()).isEqualTo("{\"className\":\"" + ITEMS + "\",\"method\":\"find(int)\","
                + "\"script\":\"" + title + "const recorded = () => {\\n  if (arg0 === 1) return \\\"item1\\\"\\n"
                + "  return proceed()  // 記録にない引数では、元の処理を行う\\n}\\nrecorded()\",\"notes\":[],"
                + "\"conditional\":true,\"unconditional\":{\"script\":\"" + title + "\\\"item1\\\"\",\"notes\":[]},"
                + "\"registered\":false}");
        assertThat(client.get("/stubs").body()).isEqualTo("{\"stubs\":[]}");

        assertError(client.get("/record-script?id=" + id + "&call=2"), 404, "RECORD_NOT_FOUND");
        assertError(client.get("/record-script?id=" + (id + 1) + "&call=0"), 404, "RECORD_NOT_FOUND");
        assertError(client.get("/record-script?id=" + id), 400, "INVALID_REQUEST");
    }

    private JsonNode script(long id) {
        Response response = client.get("/record-script?id=" + id + "&call=1");
        assertThat(response.status()).as(response.body()).isEqualTo(200);
        return response.json();
    }

    private void putItemStub(String script) {
        assertThat(client.put(query("/stub", "className", ITEMS, "method", "find"),
                ApiClient.json(Map.of("script", script))).status()).isEqualTo(200);
    }

    @Test
    void 登録済みのスタブがあればregisteredを真にし書き足せればcombinedを付ける() {
        long first = recorded("/items/1").get("id").longValue();
        app.get("/items/2");
        long second = records(2).getFirst().get("id").longValue();
        enable(false);

        putItemStub("9999");
        JsonNode script = script(first);
        assertThat(script.propertyNames()).containsExactly("className", "method", "script", "notes", "conditional",
                "unconditional", "registered");
        assertThat(script.get("registered").booleanValue()).isTrue();

        putItemStub(script.get("script").stringValue());
        script = script(second);
        assertThat(script.propertyNames()).containsExactly("className", "method", "script", "notes", "conditional",
                "unconditional", "registered", "combined");
        assertThat(script.get("registered").booleanValue()).isTrue();
        assertThat(script.get("script").stringValue()).doesNotContain("arg0 === 1");
        assertThat(script.get("combined").propertyNames()).containsExactly("script", "notes");
        assertThat(script.at("/combined/notes").toString()).isEqualTo("[]");
        assertThat(script.at("/combined/script").stringValue()).isEqualTo("""
                // 記録 #%d の find(int) と同じ結果にする
                // 記録 #%d の find(int) と同じ結果にする
                const recorded = () => {
                  if (arg0 === 2) return "item2"
                  if (arg0 === 1) return "item1"
                  return proceed()  // 記録にない引数では、元の処理を行う
                }
                recorded()""".formatted(number(first), number(second)));
        // 作るだけで、登録は変えない。
        assertThat(client.get("/stubs").json().at("/stubs/0/script").stringValue()).doesNotContain("arg0 === 2");

        client.delete("/stubs");
        assertThat(script(second).get("registered").booleanValue()).isFalse();
        assertThat(script(second).has("combined")).isFalse();
    }

    /** 応答を作る間に登録や解除があっても、失敗せず、項目が食い違わない。 */
    @Test
    void 登録と解除が続いていてもスクリプトを返す() throws Exception {
        long id = recorded("/items/1").get("id").longValue();
        enable(false);
        String made = script(id).get("script").stringValue();
        AtomicBoolean finished = new AtomicBoolean();
        try (ExecutorService executor = Executors.newSingleThreadExecutor()) {
            Future<?> changing = executor.submit(() -> {
                while (!finished.get()) {
                    putItemStub(made);
                    client.delete("/stubs");
                }
            });
            try {
                for (int i = 0; i < 100; i++) {
                    JsonNode script = script(id);
                    assertThat(script.has("combined")).isEqualTo(script.get("registered").booleanValue());
                }
            } finally {
                finished.set(true);
            }
            changing.get();
        }
    }

    @Test
    void 比べた相手と値の違う引数はスクリプトの条件に含めない() {
        long target = recorded("/items/2").get("id").longValue();
        app.get("/items/1");
        long id = records(2).getFirst().get("id").longValue();
        Response response = client.get("/record-script?id=" + id + "&call=1&target=" + target + "&targetCall=1");
        assertThat(response.status()).as(response.body()).isEqualTo(200);
        assertThat(response.body()).isEqualTo("{\"className\":\"" + ITEMS + "\",\"method\":\"find(int)\","
                + "\"script\":\"// 記録 #" + number(id) + " の find(int) と同じ結果にする\\n"
                + "// arg0 は、比べた呼出しと値が違うので、条件に含めていません\\n"
                + "// 条件にできる引数がないので、引数によらず、いつもこの結果を返します\\n\\\"item1\\\"\","
                + "\"notes\":[],\"conditional\":false,\"registered\":false,\"widened\":true}");
        JsonNode same = client.get("/record-script?id=" + id + "&call=1&target=" + id + "&targetCall=1").json();
        assertThat(same.get("conditional").booleanValue()).isTrue();
        assertThat(same.has("widened")).isFalse();

        String script = "/record-script?id=" + id + "&call=1";
        for (String query : List.of("&target=" + target, "&targetCall=1", "&target=&targetCall=1",
                "&target=" + target + "&targetCall=x", "&target=1.5&targetCall=1")) {
            assertError(client.get(script + query), 400, "INVALID_REQUEST");
        }
        Response other = client.get(script + "&target=" + target + "&targetCall=0");
        assertError(other, 400, "INVALID_REQUEST");
        assertThat(other.text("/message")).contains("同じメソッドの呼出し");
        assertError(client.get(script + "&target=" + target + "&targetCall=2"), 404, "RECORD_NOT_FOUND");
        assertError(client.get(script + "&target=" + (id + 1) + "&targetCall=1"), 404, "RECORD_NOT_FOUND");
    }

    @Test
    void 戻り値がなければresultを省きスタブが動けばstubbedを付ける() {
        client.put(query("/stub", "className", SERVICE, "method", "nothing()"), "{\"script\": \"1\"}");
        JsonNode call = recorded("/void").at("/calls/0");
        assertThat(call.propertyNames()).containsExactly("index", "depth", "className", "method", "arguments",
                "outcome", "stubbed", "replaced");
        assertThat(call.get("stubbed").booleanValue()).isTrue();
        assertThat(call.get("replaced").booleanValue()).isTrue();
        assertThat(call.get("arguments")).isEmpty();
    }

    @Test
    void 一覧と1件には最初の呼出しと動いたスタブの有無を付ける() {
        enable(true);
        app.get("/items/2");
        client.put(query("/stub", "className", SERVICE, "method", "nothing()"), "{\"script\": \"1\"}");
        app.get("/void");
        List<JsonNode> records = records(2);
        JsonNode stubbed = records.get(0);
        JsonNode plain = records.get(1);

        assertThat(stubbed.propertyNames()).containsExactly("id", "startedAt", "request", "status", "callCount",
                "stubbed", "replaced", "firstCall");
        assertThat(stubbed.get("stubbed").booleanValue()).isTrue();
        assertThat(stubbed.get("replaced").booleanValue()).isTrue();
        assertThat(stubbed.get("firstCall").toString())
                .isEqualTo("{\"className\":\"" + SERVICE + "\",\"method\":\"nothing()\",\"arguments\":[]}");
        assertThat(plain.has("stubbed")).isFalse();
        assertThat(plain.has("replaced")).isFalse();
        assertThat(plain.at("/firstCall/method").stringValue()).isEqualTo("load(int)");
        assertThat(plain.at("/firstCall/arguments").toString()).isEqualTo("[\"2\"]");

        JsonNode detail = detail(stubbed);
        assertThat(detail.propertyNames()).containsExactly("id", "startedAt", "request", "status", "callCount",
                "stubbed", "replaced", "firstCall", "calls");
        assertThat(detail.get("firstCall")).isEqualTo(stubbed.get("firstCall"));
    }

    @Test
    void 入れ子の内側だけでスタブが動いても一覧にstubbedを付ける() {
        client.put(query("/stub", "className", ITEMS, "method", "find(int)"), "{\"script\": \"java.util.Optional.of('x')\"}");
        enable(true);
        app.get("/items/1");
        JsonNode record = records(1).getFirst();
        assertThat(record.get("stubbed").booleanValue()).isTrue();
        assertThat(record.at("/firstCall/method").stringValue()).isEqualTo("load(int)");
        JsonNode calls = detail(record).get("calls");
        assertThat(calls.get(0).has("stubbed")).isFalse();
        assertThat(calls.get(1).get("stubbed").booleanValue()).isTrue();
    }

    @Test
    void 元の処理の結果をそのまま返した呼出しにはreplacedを偽で付ける() {
        client.put(query("/stub", "className", SERVICE, "method", "load(int)"), "{\"script\": \"proceed()\"}");
        putItemStub("arg0 === 1 ? 'x' : proceed()");
        enable(true);
        app.get("/items/1");
        app.get("/items/2");
        app.get("/items/0");
        awaitCalls(records(3).getFirst(), 3);
        for (JsonNode record : records(3)) {
            boolean replaced = record.get("request").stringValue().equals("GET /ctx/items/1");
            assertThat(record.get("stubbed").booleanValue()).isTrue();
            assertThat(record.get("replaced").booleanValue()).as(record.toString()).isEqualTo(replaced);
            JsonNode detail = detail(record);
            assertThat(detail.get("replaced").booleanValue()).isEqualTo(replaced);
            assertThat(detail.at("/calls/0/replaced").booleanValue()).isFalse();
            assertThat(detail.at("/calls/1/replaced").booleanValue()).isEqualTo(replaced);
        }
        assertThat(detail(records(3).getLast()).at("/calls/1").propertyNames()).containsExactly("index", "depth",
                "className", "method", "arguments", "outcome", "result", "stubbed", "replaced");
    }

    @Test
    void 新しい順に返し止めても残り消せばなくなる() {
        enable(true);
        app.get("/items/1");
        app.get("/items/2");
        app.get("/items/3");
        assertThat(records(3)).extracting(record -> record.get("request").stringValue()).doesNotHaveDuplicates();
        assertThat(list()).extracting(record -> record.get("id").longValue())
                .isSortedAccordingTo((a, b) -> Long.compare(b, a));
        enable(false);
        app.get("/items/4");
        assertThat(list()).hasSize(3);
        assertThat(client.get("/recording").body()).isEqualTo(state(false));
        assertThat(client.delete("/records").body()).isEqualTo("{\"removed\":3}");
        assertThat(client.delete("/records").body()).isEqualTo("{\"removed\":0}");
        assertThat(client.get("/records").body()).isEqualTo("{\"records\":[]}");
    }

    @ParameterizedTest
    @ValueSource(strings = { "{}", "{\"enabled\": null}", "{\"enabled\": \"true\"}", "{\"enabled\": 1}", "[]", "" })
    void enabledは必須の真偽値である(String body) {
        assertError(client.put("/recording", body), 400, "INVALID_REQUEST");
        assertThat(client.get("/recording").body()).isEqualTo(state(false));
    }

    @ParameterizedTest
    @CsvSource(textBlock = """
            /items/1                       | 0
            /items/1?filtered              | 1
            /items/1?intercepted           | 1
            /items/1?filtered&intercepted  | 2
            /callable?id=2&filtered        | 1
            /send-error?filtered           | 1
            """, delimiter = '|')
    void 最初の呼出しはコントローラに入ってからのものとする(String path, int authentications) {
        JsonNode record = recorded(path);
        assertThat(methods(record).stream().filter(method -> method.startsWith("authenticate")))
                .hasSize(authentications);
        assertThat(record.at("/firstCall/method").stringValue()).isEqualTo("load(int)");
        assertThat(list().getFirst().get("firstCall")).isEqualTo(record.get("firstCall"));
    }

    @ParameterizedTest
    @CsvSource(textBlock = """
            /none?filtered              | "filter"
            /none?intercepted           | "interceptor"
            /none?filtered&intercepted  | "filter"
            /denied                     | 403
            """, delimiter = '|', quoteCharacter = '`')
    void コントローラの中で呼び出さなければ全体の最初の呼出しとする(String path, String argument) {
        assertThat(recorded(path).at("/firstCall/arguments/0").stringValue()).isEqualTo(argument);
    }

    @Test
    void 新しい記録に押し出された記録を求めれば消えた理由を示す() {
        long id = recorded("/items/1").get("id").longValue();
        for (int i = 0; i < 100; i++) {
            app.get("/items/2");
        }
        Instant deadline = Instant.now().plus(Duration.ofSeconds(10));
        while (list().getLast().get("id").longValue() == id && Instant.now().isBefore(deadline)) {
            Thread.onSpinWait();
        }
        long kept = list().getFirst().get("id").longValue();
        for (String path : List.of("/record?id=" + id, "/record-script?id=" + id + "&call=1",
                "/record-script?id=" + kept + "&call=1&target=" + id + "&targetCall=1",
                "/comparison?base=" + id + "&target=" + kept, "/comparison?base=" + kept + "&target=" + id)) {
            Response response = client.get(path);
            assertError(response, 404, "RECORD_NOT_FOUND");
            assertThat(response.text("/message")).as(path).isEqualTo("記録 " + number(id)
                    + " は、新しい記録に押し出されて消えました(残るのは新しい100件まで)。リクエストを送り直して、記録し直してください。"
                    + "同じ内容では成功しないときは、番号などの値を変えて送ってください。");
        }

        client.delete("/records");
        assertThat(client.get("/record?id=" + kept).text("/message")).isEqualTo("記録 " + number(kept)
                + " がありません。記録は、消したときと、対象アプリを起動し直したときになくなります");
    }

    @Test
    void 記録の指定の誤り() {
        assertError(client.get("/record?id=999999"), 404, "RECORD_NOT_FOUND");
        assertThat(client.get("/record?id=999999").text("/message")).startsWith("記録 99999 がありません。");
        for (String path : List.of("/record", "/record?id=", "/record?id=x", "/record?id=1.5",
                "/record?id=99999999999999999999")) {
            assertError(client.get(path), 400, "INVALID_REQUEST");
        }
        assertError(client.post("/records", "{}"), 405, "HTTP_METHOD_NOT_ALLOWED");
        assertError(client.send("PUT", "/recording", "text/plain", "{\"enabled\": true}"), 415,
                "UNSUPPORTED_MEDIA_TYPE");
    }

    @Test
    void APIへの要求と呼出しのないリクエストは残さない() {
        enable(true);
        assertThat(client.post("/invocations", ApiClient.json(
                Map.of("className", SERVICE, "method", "load", "script", "[1]"))).text("/value"))
                .isEqualTo("item1");
        app.get("/none");
        app.get("/items/1");
        assertThat(records(1).getFirst().get("request").stringValue()).isEqualTo("GET /ctx/items/1");
    }

    @Test
    void 本文のパラメータを読むアプリの処理に影響しない() {
        enable(true);
        assertThat(app.send("POST", "/items?x=1", "application/x-www-form-urlencoded", "id=5").body())
                .isEqualTo("item5");
        // 本文の内容は残さない。
        assertThat(records(1).getFirst().get("request").stringValue()).isEqualTo("POST /ctx/items?x=1");
    }

    /** エラー画面がステータスを 501 に変えても、例外が届いたことが分かるよう 500 とする。 */
    @Test
    void 例外がコンテナまで届けば500とし例外を残す() {
        enable(true);
        assertThat(app.get("/items/0").status()).isEqualTo(501);
        // エラー画面への転送の後で、もう一度記録される。
        JsonNode record = awaitCalls(3);
        assertThat(record.get("status").intValue()).isEqualTo(500);
        assertThat(record.get("exception").toString())
                .isEqualTo("{\"type\":\"java.lang.IllegalStateException\",\"message\":\"ありません: 0\"}");
        assertThat(methods(record)).containsExactly("load(int)[\"0\"]", "find(int)[\"0\"]", "describe(int)[\"500\"]");
        JsonNode call = record.at("/calls/0");
        assertThat(call.propertyNames()).containsExactly("index", "depth", "className", "method", "arguments",
                "outcome", "exception");
        assertThat(call.get("outcome").stringValue()).isEqualTo("THREW");
        assertThat(call.get("exception")).isEqualTo(record.get("exception"));
        assertThat(record.propertyNames()).containsExactly("id", "startedAt", "request", "status", "exception",
                "callCount", "firstCall", "calls");
    }

    /** 記録が1つあり、その呼出しが指定した件数になるまで待つ。 */
    private JsonNode awaitCalls(int count) {
        return awaitCalls(records(1).getFirst(), count);
    }

    /** 記録の呼出しが、指定した件数になるまで待つ。 */
    private JsonNode awaitCalls(JsonNode record, int count) {
        Instant deadline = Instant.now().plus(Duration.ofSeconds(10));
        while (true) {
            JsonNode detail = detail(record);
            if (detail.get("callCount").intValue() >= count || Instant.now().isAfter(deadline)) {
                assertThat(detail.get("calls")).as(detail.toString()).hasSize(count);
                return detail;
            }
            Thread.onSpinWait();
        }
    }

    @Test
    void sendErrorではエラー画面が決めた最終的なステータスを残す() {
        enable(true);
        assertThat(app.get("/send-error").status()).isEqualTo(410);
        JsonNode record = awaitCalls(3);
        assertThat(methods(record).getLast()).isEqualTo("describe(int)[\"409\"]");
        assertThat(record.get("status").intValue()).isEqualTo(410);
        assertThat(record.has("exception")).isFalse();
    }

    @Test
    void 認証などのフィルタが返した応答と呼出しも残す() {
        JsonNode record = recorded("/denied");
        assertThat(record.get("status").intValue()).isEqualTo(403);
        assertThat(methods(record)).containsExactly("describe(int)[\"403\"]");
    }

    @Test
    void 非同期の処理では終わったときのステータスを残し別のスレッドの呼出しは残さない() {
        enable(true);
        assertThat(app.get("/callable?id=2").body()).isEqualTo("item2");
        JsonNode record = detail(records(1).getFirst());
        assertThat(record.get("status").intValue()).isEqualTo(200);
        assertThat(methods(record)).containsExactly("load(int)[\"1\"]", "find(int)[\"1\"]");
    }

    @Test
    void 非同期の処理で投げられた例外も残す() {
        enable(true);
        assertThat(app.get("/callable?id=0").status()).isEqualTo(501);
        JsonNode record = awaitCalls(3);
        assertThat(record.get("status").intValue()).isEqualTo(500);
        assertThat(record.at("/exception/message").stringValue()).isEqualTo("ありません: 0");
        assertThat(methods(record)).containsExactly("load(int)[\"1\"]", "find(int)[\"1\"]", "describe(int)[\"500\"]");
    }

    @Test
    void 別のスレッドで応答を終えるリクエストも残す() {
        enable(true);
        assertThat(app.get("/async-complete").status()).isEqualTo(202);
        assertThat(records(1).getFirst().get("status").intValue()).isEqualTo(202);
    }

    @Test
    void 記録の途中で止めても消しても処理中のリクエストは終わりまで記録する(@Autowired Endpoints endpoints)
            throws Exception {
        endpoints.gate = new Gate();
        try (ExecutorService executor = Executors.newSingleThreadExecutor()) {
            enable(true);
            Future<Response> running = executor.submit(() -> app.get("/gate"));
            endpoints.gate.entered.await();
            assertThat(list()).as("終わっていないリクエスト").isEmpty();
            enable(false);
            client.delete("/records");
            endpoints.gate.opened.countDown();
            assertThat(running.get().body()).isEqualTo("item2");
        }
        assertThat(methods(detail(records(1).getFirst()))).hasSize(4);
    }

    @Test
    void 途中から始めたときは処理中のリクエストを記録しない(@Autowired Endpoints endpoints) throws Exception {
        endpoints.gate = new Gate();
        try (ExecutorService executor = Executors.newSingleThreadExecutor()) {
            Future<Response> running = executor.submit(() -> app.get("/gate"));
            endpoints.gate.entered.await();
            enable(true);
            endpoints.gate.opened.countDown();
            assertThat(running.get().body()).isEqualTo("item2");
        }
        app.get("/items/1");
        assertThat(records(1).getFirst().get("request").stringValue()).isEqualTo("GET /ctx/items/1");
    }

    @Test
    void 呼出しが多すぎれば1000件まで残しtruncatedを付ける() {
        enable(true);
        app.get("/many?count=1000");
        assertThat(records(1).getFirst().has("truncated")).isFalse();
        client.delete("/records");
        app.get("/many?count=1001");
        JsonNode record = detail(records(1).getFirst());
        assertThat(record.get("truncated").booleanValue()).isTrue();
        assertThat(record.get("callCount").intValue()).isEqualTo(1000);
        assertThat(record.get("calls")).hasSize(1000);
    }

    @Test
    void 並行するリクエストを混ぜずに記録する() throws Exception {
        enable(true);
        try (ExecutorService executor = Executors.newFixedThreadPool(8)) {
            List<Future<Response>> futures = new ArrayList<>();
            IntStream.rangeClosed(1, 40).forEach(i -> futures.add(executor.submit(() -> app.get("/items/" + i))));
            for (Future<Response> future : futures) {
                assertThat(future.get().status()).isEqualTo(200);
            }
        }
        for (JsonNode record : records(40)) {
            String id = record.get("request").stringValue().replaceAll(".*/", "");
            assertThat(methods(detail(record))).containsExactly("load(int)[\"" + id + "\"]",
                    "find(int)[\"" + id + "\"]");
        }
    }

    /** 指定した要求を順に送り、最初と最後の記録を比べる。 */
    private Response compare(String base, String target) {
        enable(true);
        app.get(base);
        long baseId = records(1).getFirst().get("id").longValue();
        app.get(target);
        return client.get("/comparison?base=" + baseId + "&target=" + records(2).getFirst().get("id").longValue());
    }

    @Test
    void 二つの記録を比べる() {
        Response response = compare("/items/1", "/items/2");
        assertThat(response.status()).isEqualTo(200);
        List<JsonNode> records = list();
        long base = records.getLast().get("id").longValue();
        String call = "{\"index\":%d,\"depth\":%d,\"className\":\"%s\",\"method\":\"%s\",\"arguments\":[\"%d\"],\"outcome\":\"RETURNED\",\"result\":\"%s\"}";
        assertThat(response.body()).isEqualTo("{\"base\":" + base + ",\"target\":" + (base + 1) + ",\"argumentsDiffer\":true,\"differences\":["
                + "{\"kind\":\"VALUE\",\"base\":"
                + call.formatted(1, 1, ITEMS, "find(int)", 1, "Optional[\\\"item1\\\"]") + ",\"target\":"
                + call.formatted(1, 1, ITEMS, "find(int)", 2, "Optional[\\\"item2\\\"]") + "},"
                + "{\"kind\":\"VALUE\",\"base\":"
                + call.formatted(0, 0, SERVICE, "load(int)", 1, "\\\"item1\\\"") + ",\"target\":"
                + call.formatted(0, 0, SERVICE, "load(int)", 2, "\\\"item2\\\"") + "}],"
                + "\"suggested\":0,\"rollbackPoints\":[]}");
    }

    @Test
    void 比べた候補の名前でスタブを登録すれば失敗しなくなる() {
        JsonNode comparison = compare("/items/1", "/items/0").json();
        assertThat(comparison.get("differences")).extracting(difference -> difference.get("kind").stringValue())
                .startsWith("PRESENCE", "EXCEPTION");
        JsonNode suggested = comparison.get("differences").get(comparison.get("suggested").intValue());
        assertThat(suggested.at("/target/method").stringValue()).isEqualTo("find(int)");
        client.put(query("/stub", "className", suggested.at("/target/className").stringValue(), "method",
                suggested.at("/target/method").stringValue()), "{\"script\": \"'stub'\"}");
        assertThat(app.get("/items/0").body()).isEqualTo("stub");
    }

    @Test
    void 違いがなければsuggestedを省き記録の外の失敗ならoutsideCallsを付ける() {
        JsonNode same = compare("/items/1", "/items/1").json();
        assertThat(same.propertyNames()).containsExactly("base", "target", "differences", "rollbackPoints");
        client.delete("/records");
        // どちらも void のメソッドを1度呼び、片方だけが別の理由で失敗する。
        JsonNode outside = compare("/void", "/void-then-teapot").json();
        assertThat(outside.get("differences")).isEmpty();
        assertThat(outside.get("outsideCalls").booleanValue()).isTrue();
    }

    @Test
    void 比べる記録の指定の誤り() {
        assertError(client.get("/comparison?base="), 400, "INVALID_REQUEST");
        assertError(client.get("/comparison?target=1.5"), 400, "INVALID_REQUEST");
        assertError(client.get("/comparison?base=x&target=1"), 400, "INVALID_REQUEST");
        assertError(client.get("/comparison?base=1"), 404, "RECORD_NOT_FOUND");
        assertError(client.get("/comparison?base=999999&target=999999"), 404, "RECORD_NOT_FOUND");
    }

    /** 引数の値の違う、load(1)(中で find(1))と load(2)(中で find(2))を、続けて呼ぶ要求と比べる。 */
    @Test
    void widenedは内容の違うリクエストと比べて引数が条件から外れるときだけ付ける(@Autowired Endpoints endpoints) {
        endpoints.gate = new Gate();
        endpoints.gate.opened.countDown();
        enable(true);
        app.get("/gate");
        app.get("/items/1");
        app.get("/items/2");
        List<JsonNode> records = records(3);
        String gate = "&target=" + records.getLast().get("id").longValue() + "&targetCall=";
        String one = "/record-script?call=1&id=" + records.get(1).get("id").longValue() + gate;
        String two = "/record-script?call=1&id=" + records.getFirst().get("id").longValue() + gate;
        // 最初の load の引数が同じなら、内容の同じリクエストとみなす。
        assertThat(client.get(one + 3).json().get("conditional").booleanValue()).isFalse();
        assertThat(client.get(one + 3).json().has("widened")).isFalse();
        assertThat(client.get(two + 1).json().get("widened").booleanValue()).isTrue();
        assertThat(client.get(two + 3).json().get("conditional").booleanValue()).isTrue();
        assertThat(client.get(two + 3).json().has("widened")).isFalse();
    }

    @Test
    void 比べる記録を省けば勧める組か決めたほうに合う相手と比べる() {
        Response none = client.get("/comparison");
        assertError(none, 404, "RECORD_NOT_FOUND");
        assertThat(none.text("/message")).startsWith("比べる相手の記録がありません。");
        enable(true);
        app.get("/void");
        assertThat(records(1).getFirst().propertyNames()).doesNotContain("suggestedBase", "suggestedTarget");
        assertThat(client.get("/records").json().has("suggested")).isFalse();
        // 同じリクエストを、スタブで失敗させる。
        client.put(query("/stub", "className", SERVICE, "method", "nothing()"),
                "{\"script\": \"throw new (Java.type('java.lang.IllegalStateException'))('x')\"}");
        app.get("/void");
        List<JsonNode> records = records(2);
        // エラー画面の処理が終わると、その呼出しを加えて置き換わる。比べる途中で変わらないよう、待つ。
        awaitCalls(records.getFirst(), 2);
        long target = records.getFirst().get("id").longValue();
        long base = records.getLast().get("id").longValue();
        assertThat(records.getFirst().get("suggestedBase").longValue()).isEqualTo(base);
        assertThat(records.getFirst().has("suggestedTarget")).isFalse();
        assertThat(records.getLast().get("suggestedTarget").longValue()).isEqualTo(target);
        assertThat(records.getLast().has("suggestedBase")).isFalse();
        assertThat(client.get("/records").json().get("suggested").toString())
                .isEqualTo("{\"base\":" + base + ",\"target\":" + target + "}");
        assertThat(detail(records.getFirst()).propertyNames()).doesNotContain("suggestedBase", "suggestedTarget");

        String compared = client.get("/comparison?base=" + base + "&target=" + target).body();
        assertThat(compared).startsWith("{\"base\":" + base + ",\"target\":" + target + ",\"differences\":[{");
        for (String query : List.of("", "?base=" + base, "?target=" + target,
                "?base=" + number(base) + "&target=" + number(target))) {
            assertThat(client.get("/comparison" + query).body()).as(query).isEqualTo(compared);
        }
        for (String query : List.of("?base=" + target, "?target=" + base)) {
            assertError(client.get("/comparison" + query), 404, "RECORD_NOT_FOUND");
        }
    }

    @Test
    void 記録の開始と停止と消去を監査ログに残す(CapturedOutput output) {
        enable(true);
        enable(false);
        client.delete("/records");
        assertThat(output).contains("RECORD_START class=- method=- result=OK from=127.0.0.1",
                "RECORD_STOP class=- method=- result=OK from=127.0.0.1",
                "RECORD_CLEAR class=- method=- result=removed:0 from=127.0.0.1");
    }
}
