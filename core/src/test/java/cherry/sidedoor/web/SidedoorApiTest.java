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

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.test.web.server.LocalServerPort;

import cherry.sidedoor.web.ApiClient.Response;
import tools.jackson.databind.JsonNode;

@SpringBootTest(classes = TargetApplication.class, webEnvironment = WebEnvironment.RANDOM_PORT, properties = {
        "server.servlet.context-path=/ctx", "logging.level.cherry.sidedoor.audit=DEBUG" })
@ExtendWith(OutputCaptureExtension.class)
class SidedoorApiTest {

    private static final String SERVICE = TargetService.class.getName();

    /** このテストのアプリには、スタブを動かすアスペクトがない。 */
    private static final String INEFFECTIVE = "\"ineffective\":\"アスペクトの範囲に入っていません。スタブを動かすアスペクトがあるかと、そのポイントカットを確かめてください\"";

    @LocalServerPort
    private int port;

    private ApiClient client;

    @BeforeEach
    void setUp() {
        client = new ApiClient(port, "/ctx/sidedoor/v1");
        client.delete("/stubs");
    }

    private Response invoke(String method, @Nullable String script) {
        Map<String, @Nullable String> body = new HashMap<>();
        body.put("className", SERVICE);
        body.put("method", method);
        body.put("script", script);
        return client.post("/invocations", ApiClient.json(body));
    }

    private static String stub(String method) {
        return query("/stub", "className", SERVICE, "method", method);
    }

    private static void assertError(Response response, int status, String code) {
        assertThat(response.status()).as(response.body()).isEqualTo(status);
        assertThat(response.contentType()).startsWith("application/json");
        assertThat(response.text("/code")).isEqualTo(code);
        assertThat(response.text("/message")).isNotBlank();
    }

    @Test
    void 対象アプリの設定は対象アプリの応答には効いている() {
        ApiClient app = new ApiClient(port, "/ctx");
        assertThat(app.send("GET", "/app", null, null, "API-Version", "1", "X-User", "a").body())
                .isEqualTo("wrapped:app");
        // バージョンのヘッダがない要求は失敗する。
        assertThat(app.send("GET", "/app", null, null, "X-User", "a").body()).isEqualTo("wrapped:handled by application");
        assertThat(app.send("GET", "/app", null, null, "API-Version", "1", "X-User", "a", "Origin",
                "http://evil.example").headers().firstValue("Access-Control-Allow-Origin")).contains("*");
    }

    @Test
    void 呼出しの戻り値を返す() {
        Response response = invoke("add(long,long)", "[3, 4]");
        assertThat(response.status()).isEqualTo(200);
        assertThat(response.contentType()).startsWith("application/json");
        assertThat(response.body()).isEqualTo("{\"outcome\":\"RETURNED\",\"className\":\"" + SERVICE
                + "\",\"method\":\"add(long,long)\",\"type\":\"java.lang.Long\",\"value\":7,\"text\":\"7\"}");
    }

    @Test
    void 戻り値がなければvalueはnullになる() {
        for (Response response : List.of(invoke("nothing", null), invoke("echo", "null"))) {
            assertThat(response.json().propertyNames()).containsExactly("outcome", "className", "method", "value", "text");
            assertThat(response.json().get("value").isNull()).isTrue();
            assertThat(response.text("/text")).isEqualTo("null");
        }
    }

    @Test
    void 数値の精度を保ち日時はISO形式で返す() {
        Response response = invoke("dto", null);
        assertThat(response.text("/text")).isEqualTo("""
                {
                  "userId" : 9007199254740993,
                  "createdAt" : "2026-01-02T03:04:05",
                  "amount" : 1.10
                }""");
        assertThat(response.json().at("/value/userId").longValue()).isEqualTo(9007199254740993L);
        assertThat(invoke("decimals", null).text("/text")).contains("12345678901234567890.1234567890");
        assertThat(invoke("echo", "9223372036854775807n").text("/text")).isEqualTo("9223372036854775807");
        assertThat(invoke("empty", null).text("/text").replaceAll("\\s", "")).isEqualTo("{}");
    }

    @ParameterizedTest
    @CsvSource({ "cycle, Node!", "listCycle, java.util.ArrayList@", "broken, cherry.sidedoor.web.TargetService$Broken@" })
    void 戻り値をJSONにできなければserializationErrorを返す(String method, String text) {
        Response response = invoke(method, null);
        assertThat(response.status()).isEqualTo(200);
        assertThat(response.text("/outcome")).isEqualTo("RETURNED");
        assertThat(response.json().get("value").isNull()).isTrue();
        assertThat(response.text("/text")).startsWith(text);
        assertThat(response.text("/type")).isNotEmpty();
        assertThat(response.text("/serializationError/type")).isNotEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = { "{broken", "", "1 2", "[1" })
    void 戻り値が不正なJSONを出力しても応答は正しいJSONになる(String raw) {
        Response response = invoke("raw", "'" + raw + "'");
        assertThat(response.status()).isEqualTo(200);
        assertThat(response.json().get("value").isNull()).isTrue();
        assertThat(response.text("/text")).startsWith("RawColumn[json=");
        assertThat(response.text("/serializationError/type")).isNotEmpty();
    }

    @Test
    void 正しいJSONと桁の多い数値はそのまま返す() {
        assertThat(invoke("raw", "'{\"a\": [1.10]}'").text("/text")).contains("[1.10]");
        assertThat(invoke("hugeNumber", null).body()).contains("\"value\":1" + "0".repeat(5000) + ",");
    }

    @Test
    void メッセージを取得できない例外でも応答を返す() {
        Response response = invoke("throwingBrokenMessage", null);
        assertThat(response.status()).isEqualTo(200);
        assertThat(response.text("/outcome")).isEqualTo("THREW");
        assertThat(response.text("/exception/type")).isEqualTo(TargetService.BrokenMessageException.class.getName());
    }

    @Test
    void 不正なサロゲートを含む文字列でも応答を返す() {
        Response response = invoke("loneSurrogate", null);
        assertThat(response.status()).isEqualTo(200);
        assertThat(response.text("/value")).endsWith("x");
    }

    @Test
    void 呼び出したメソッドが投げた例外を200で返す() {
        Response response = invoke("throwing", null);
        assertThat(response.status()).isEqualTo(200);
        JsonNode json = response.json();
        assertThat(json.propertyNames()).containsExactly("outcome", "className", "method", "exception");
        assertThat(json.at("/outcome").stringValue()).isEqualTo("THREW");
        assertThat(json.at("/exception/type").stringValue()).isEqualTo("java.lang.IllegalStateException");
        assertThat(json.at("/exception/message").stringValue()).isEqualTo("thrown");
        assertThat(json.at("/exception/stackTrace/0").stringValue()).contains("TargetService.throwing");
        assertThat(json.at("/exception/cause/message").stringValue()).isEqualTo("cause");
        // 循環しているので、ここで打ち切る。
        assertThat(json.at("/exception/cause").has("cause")).isFalse();
    }

    /** 待たずに返すと、後で失敗しても、CLI では成功に見える。 */
    @Test
    void 非同期のメソッドは終わるのを待って中身を返す() {
        Response returned = invoke("addLater", "[3, 4]");
        assertThat(returned.text("/outcome")).isEqualTo("RETURNED");
        assertThat(returned.text("/type")).isEqualTo("java.lang.Long");
        assertThat(returned.text("/text")).isEqualTo("7");
        Response threw = invoke("addLater", "[9223372036854775807n, 1]");
        assertThat(threw.text("/outcome")).isEqualTo("THREW");
        assertThat(threw.text("/exception/type")).isEqualTo("java.lang.ArithmeticException");
    }

    @Test
    void 呼出しのエラー() {
        assertError(invoke("none", null), 404, "METHOD_NOT_FOUND");
        assertError(invoke("add(long,long)", "[1]"), 422, "ARGUMENT_MISMATCH");
        assertError(invoke("nothing", "foo"), 422, "SCRIPT_ERROR");
        assertError(invoke("add(", null), 400, "INVALID_REQUEST");
        assertError(client.post("/invocations", "{\"className\":\"no.such.Type\",\"method\":\"a\"}"), 404,
                "CLASS_NOT_FOUND");
        assertError(client.post("/invocations", "{\"className\":\"java.util.Optional\",\"method\":\"get\"}"), 404,
                "BEAN_NOT_FOUND");
        assertError(client.post("/invocations", ApiClient.json(
                Map.of("className", SERVICE, "method", "nothing", "beanName", "none"))), 404, "BEAN_NOT_FOUND");
    }

    @Test
    void 複数該当するときは候補を返す() {
        Response response = invoke("add", "[1, 2]");
        assertError(response, 409, "METHOD_AMBIGUOUS");
        assertThat(response.json().get("candidates")).extracting(JsonNode::stringValue)
                .containsExactly("add(int,int)", "add(long,long)");
        assertThat(response.json().has("exception")).isFalse();
    }

    @Test
    void 原因の例外があればexceptionを返す() {
        Response response = invoke("nothing", "throw new (Java.type('java.io.IOException'))('io')");
        assertError(response, 422, "SCRIPT_ERROR");
        assertThat(response.text("/exception/type")).isEqualTo("java.io.IOException");
        assertThat(response.json().has("candidates")).isFalse();
    }

    @ParameterizedTest
    @ValueSource(strings = { "", "null", "[]", "\"x\"", "{", "{} x", "{\"method\":\"nothing\"}",
            "{\"className\":\" \",\"method\":\"nothing\"}", "{\"className\":null,\"method\":\"nothing\"}",
            "{\"className\":\"java.lang.String\"}", "{\"className\":1,\"method\":\"nothing\"}" })
    void 本文の誤りはINVALID_REQUESTになる(String body) {
        assertError(client.post("/invocations", body), 400, "INVALID_REQUEST");
    }

    @Test
    void 未知の項目は無視しnullは省略と同じに扱う() {
        assertThat(client.post("/invocations", "{\"className\":\"" + SERVICE
                + "\",\"method\":\"nothing\",\"beanName\":null,\"script\":null,\"unknown\":{\"a\":1}}").status())
                .isEqualTo(200);
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = { "text/plain", "application/x-www-form-urlencoded", "multipart/form-data; boundary=x",
            "application/problem+json", "application/*", "x" })
    void ContentTypeがJSONでなければ415になる(@Nullable String contentType) {
        String body = "{\"className\":\"" + SERVICE + "\",\"method\":\"nothing\"}";
        assertError(client.send("POST", "/invocations", contentType, body), 415, "UNSUPPORTED_MEDIA_TYPE");
        assertError(client.send("PUT", stub("nothing"), contentType, "{\"script\":\"1\"}"), 415,
                "UNSUPPORTED_MEDIA_TYPE");
    }

    @Test
    void ContentTypeの文字コードとAcceptは問わない() {
        String body = "{\"className\":\"" + SERVICE + "\",\"method\":\"echo\",\"script\":\"'あ'\"}";
        Response response = client.send("POST", "/invocations", "application/json;charset=UTF-8", body, "Accept",
                "text/html");
        assertThat(response.status()).isEqualTo(200);
        assertThat(response.text("/value")).isEqualTo("あ");
    }

    /** スタブの一覧の応答。対象アプリを起動した時刻は、確かめてから除く。 */
    private String stubs(String path) {
        String body = client.get(path).body();
        // テストはクラスのディレクトリから動くので、版は分からず、項目が省かれる。
        assertThat(body).startsWith("{\"startedAt\":\"20").contains("\",\"stubs\":[").doesNotContain("version");
        assertThat(client.get(path).json().get("startedAt")).as("起動し直すまで変わらない")
                .isEqualTo(client.get("/stubs").json().get("startedAt"));
        return body.replaceFirst("\"startedAt\":\"[^\"]*\",", "");
    }

    /** アプリの jar にまとめ直されていると、マニフェストにはアプリの版が書いてある。 */
    @Test
    void ほかのjarの版をcoreの版と取り違えない() {
        Package other = SpringApplication.class.getPackage();
        assertThat(other.getImplementationVersion()).isNotNull();
        assertThat(SidedoorServlet.version(other)).isNull();
    }

    @Test
    void スタブを登録し取得し解除する() {
        assertError(client.get(stub("add(long,long)")), 404, "STUB_NOT_FOUND");
        assertThat(client.delete(stub("add(long,long)")).body()).isEqualTo("{\"removed\":0}");

        String expected = "{\"className\":\"" + SERVICE + "\",\"method\":\"add(long,long)\",\"script\":\"9999\",\"runs\":0,\"replaced\":0,\"failed\":0,\"skipped\":0," + INEFFECTIVE + "}";
        Response put = client.put(stub("add( long, long )"), "{\"script\":\"9999\"}");
        assertThat(put.status()).isEqualTo(200);
        assertThat(put.body()).isEqualTo(expected);
        assertThat(client.get(stub("add(long,long)")).body()).isEqualTo(expected);
        assertThat(stubs("/stubs")).isEqualTo("{\"stubs\":[" + expected + "]}");
        assertThat(client.get(query("/stubs", "className", SERVICE)).body()).contains("9999");
        assertThat(stubs(query("/stubs", "className", "no.such.Type"))).isEqualTo("{\"stubs\":[]}");

        assertThat(client.delete(stub("add(long,long)")).body()).isEqualTo("{\"removed\":1}");
        assertThat(stubs("/stubs")).isEqualTo("{\"stubs\":[]}");
    }

    @Test
    void スタブを一括解除する() {
        client.put(stub("nothing"), "{\"script\":\"1\"}");
        client.put(stub("dto"), "{\"script\":\"1\"}");
        assertThat(client.delete(query("/stubs", "className", "no.such.Type")).body()).isEqualTo("{\"removed\":0}");
        assertThat(client.delete(query("/stubs", "className", SERVICE)).body()).isEqualTo("{\"removed\":2}");
        assertThat(client.delete("/stubs").body()).isEqualTo("{\"removed\":0}");
    }

    @Test
    void 名前を付けて同じメソッドに複数のスタブを登録し動かす順に返す(CapturedOutput output) {
        String named = query("/stub", "className", SERVICE, "method", "add(long,long)", "name", "注文 A&1");
        assertThat(client.put(stub("add(long,long)"), "{\"script\":\"proceed() + 100\"}").json().has("name")).isFalse();
        Response put = client.put(named, "{\"script\":\"arg0 === 1 ? 9 : proceed()\"}");
        assertThat(put.body()).isEqualTo("{\"className\":\"" + SERVICE + "\",\"method\":\"add(long,long)\","
                + "\"name\":\"注文 A&1\",\"script\":\"arg0 === 1 ? 9 : proceed()\",\"runs\":0,\"replaced\":0,\"failed\":0,\"skipped\":0," + INEFFECTIVE + "}");

        assertThat(client.get("/stubs").json().get("stubs").valueStream().map(each -> each.path("name").asString("-")))
                .containsExactly("注文 A&1", "-");
        assertThat(output).contains("STUB_PUT class=" + SERVICE + " method=add(long,long)@注文 A&1 result=OK");

        assertThat(client.delete(named).body()).isEqualTo("{\"removed\":1}");
        assertError(client.get(named), 404, "STUB_NOT_FOUND");
        assertThat(client.get(stub("add(long,long)")).status()).isEqualTo(200);
        assertError(client.put(query("/stub", "className", SERVICE, "method", "add(long,long)", "name", "a/b"),
                "{\"script\":\"1\"}"), 400, "INVALID_REQUEST");
    }

    @Test
    void スタブのエラー() {
        assertError(client.put(stub("add(long,long)"), "{\"script\":\" \"}"), 400, "INVALID_REQUEST");
        assertError(client.put(stub("add(long,long)"), "{}"), 400, "INVALID_REQUEST");
        assertError(client.put(stub("add(long,long)"), "{\"script\":\"var x = ;\"}"), 422, "SCRIPT_ERROR");
        assertError(client.put(stub("add"), "{\"script\":\"1\"}"), 409, "METHOD_AMBIGUOUS");
        assertError(client.put("/stub?method=add", "{\"script\":\"1\"}"), 400, "INVALID_REQUEST");
        for (String path : List.of("/stub", "/stub?className=", query("/stub", "className", SERVICE))) {
            assertError(client.get(path), 400, "INVALID_REQUEST");
            assertError(client.delete(path), 400, "INVALID_REQUEST");
        }
        assertThat(stubs("/stubs")).isEqualTo("{\"stubs\":[]}");
    }

    @Test
    void Beanの候補を返す() {
        assertThat(client.get(query("/beans", "className", SERVICE)).body())
                .isEqualTo("{\"beans\":[{\"beanName\":\"targetService\",\"className\":\"" + SERVICE + "\"}]}");
        assertThat(client.get("/beans").json().get("beans")).extracting(bean -> bean.get("beanName").stringValue())
                .contains("targetService").isSorted();
        assertError(client.get(query("/beans", "className", "no.such.Type")), 404, "CLASS_NOT_FOUND");
    }

    @Test
    void メソッドの候補を返す() {
        assertThat(client.get(query("/methods", "className", SERVICE, "methodName", "add")).body())
                .isEqualTo("{\"methods\":["
                        + "{\"method\":\"add(int,int)\",\"shortMethod\":\"add(int,int)\",\"returnType\":\"int\","
                        + "\"declaringClass\":\"" + SERVICE + "\"},"
                        + "{\"method\":\"add(long,long)\",\"shortMethod\":\"add(long,long)\",\"returnType\":\"long\","
                        + "\"declaringClass\":\"" + SERVICE + "\"}]}");
        JsonNode echo = client.get(query("/methods", "className", SERVICE, "methodName", "echo")).json();
        assertThat(echo.at("/methods/0/shortMethod").stringValue()).isEqualTo("echo(Object)");
        assertThat(client.get(query("/methods", "className", SERVICE)).json().get("methods"))
                .extracting(method -> method.get("method").stringValue()).hasSizeGreaterThan(10).isSorted();
        assertThat(client.get(query("/methods", "className", SERVICE, "methodName", "none")).body())
                .isEqualTo("{\"methods\":[]}");
        assertError(client.get("/methods"), 400, "INVALID_REQUEST");
    }

    @Test
    void 単純名による表記が重複するときは正規の表記を返す() {
        JsonNode methods = client.get(query("/methods", "className", SERVICE, "methodName", "same")).json()
                .get("methods");
        assertThat(methods).hasSize(2).allSatisfy(
                method -> assertThat(method.get("shortMethod")).isEqualTo(method.get("method")));
    }

    @Test
    void 総称型の引数の実際の型を候補に添える() {
        String repository = TargetService.ItemRepository.class.getName();
        Map<String, JsonNode> methods = new HashMap<>();
        client.get(query("/methods", "className", repository)).json().get("methods")
                .forEach(method -> methods.put(method.get("method").stringValue(), method));
        assertThat(methods.get("find(java.lang.Object)").get("actualMethod").stringValue()).isEqualTo("find(Long)");
        assertThat(methods.get("find(java.lang.Object)").get("shortMethod").stringValue()).isEqualTo("find(Object)");
        assertThat(methods.get("saveAll(java.lang.Object[])").get("actualMethod").stringValue())
                .isEqualTo("saveAll(Item[])");
        assertThat(methods.get("mixed(java.lang.Object,java.lang.String)").get("actualMethod").stringValue())
                .isEqualTo("mixed(Item,String)");
        // 消去後の型が同じ List<T> や、総称型でないメソッドには付けない。
        assertThat(methods.get("listed(java.util.List)").has("actualMethod")).isFalse();
        assertThat(methods.get("plain(java.lang.String)").has("actualMethod")).isFalse();
    }

    @Test
    void 総称型の戻り値の実際の型を候補に添える() {
        String repository = TargetService.ItemRepository.class.getName();
        assertThat(client.get(query("/methods", "className", repository, "methodName", "all")).body())
                .isEqualTo("{\"methods\":[{\"method\":\"all()\",\"shortMethod\":\"all()\","
                        + "\"returnType\":\"java.util.List\",\"declaringClass\":\""
                        + TargetService.GenericBase.class.getName() + "\",\"actualReturnType\":\"List<Item>\"}]}");
        assertThat(client.get(query("/methods", "className", TargetService.GenericBase.class.getName())).json()
                .get("methods")).isNotEmpty()
                .allSatisfy(method -> assertThat(method.has("actualReturnType")).isFalse());
    }

    @Test
    void 型変数を解決できないときと総称型でないときは実際の型を添えない() {
        String generic = TargetService.GenericBase.class.getName();
        assertThat(client.get(query("/methods", "className", generic, "methodName", "find")).body())
                .isEqualTo("{\"methods\":[{\"method\":\"find(java.lang.Object)\","
                        + "\"shortMethod\":\"find(Object)\",\"returnType\":\"void\","
                        + "\"declaringClass\":\"" + generic + "\"}]}");
        // shortMethod が正規の表記になる重複でも、総称型でなければ付けない。
        assertThat(client.get(query("/methods", "className", SERVICE, "methodName", "same")).json().get("methods"))
                .allSatisfy(method -> assertThat(method.has("actualMethod")).isFalse());
    }

    @ParameterizedTest
    @ValueSource(strings = { "/sidedoor", "/sidedoor/", "/sidedoor/v1", "/sidedoor/v1/", "/sidedoor/v1/none",
            "/sidedoor/v1/stubs/", "/sidedoor/v2/stubs" })
    void 未定義のパスはPATH_NOT_FOUNDを返す(String path) {
        for (String method : List.of("GET", "POST", "DELETE", "OPTIONS")) {
            Response response = new ApiClient(port, "/ctx").send(method, path, null, null);
            assertError(response, 404, "PATH_NOT_FOUND");
            assertThat(response.text("/message")).as(method).contains(path);
            assertThat(response.text("/message")).doesNotContain("/ctx");
        }
        Response head = new ApiClient(port, "/ctx").send("HEAD", path, null, null);
        assertThat(head.status()).isEqualTo(404);
        assertThat(head.body()).isEmpty();
    }

    @ParameterizedTest
    @CsvSource({ "/sidedoor/v1/invocations, 'GET, PUT, DELETE, OPTIONS', POST",
            "/sidedoor/v1/stubs, 'POST, PUT, OPTIONS', 'DELETE, GET'",
            "/sidedoor/v1/stub-archive, 'POST, PUT, DELETE, OPTIONS', GET",
            "/sidedoor/v1/stub, 'POST, OPTIONS', 'DELETE, GET, PUT'",
            "/sidedoor/v1/beans, 'POST, DELETE, OPTIONS', GET", "/sidedoor/v1/methods, 'PUT, DELETE, OPTIONS', GET" })
    void 許可しないHTTPメソッドはHTTP_METHOD_NOT_ALLOWEDを返す(String path, String rejected, String allow) {
        for (String method : rejected.split(", ", -1)) {
            Response response = new ApiClient(port, "/ctx").send(method, path, null, null);
            assertError(response, 405, "HTTP_METHOD_NOT_ALLOWED");
            assertThat(response.headers().firstValue("Allow")).as(method).contains(allow);
            assertThat(response.text("/message")).as(method).contains(allow);
        }
    }

    private static List<String> zipNames(byte[] zip) throws IOException {
        List<String> names = new ArrayList<>();
        try (ZipInputStream in = new ZipInputStream(new ByteArrayInputStream(zip), StandardCharsets.UTF_8)) {
            for (ZipEntry entry = in.getNextEntry(); entry != null; entry = in.getNextEntry()) {
                names.add(entry.getName() + "=" + new String(in.readAllBytes(), StandardCharsets.UTF_8));
            }
        }
        return names;
    }

    @Test
    void スタブをZIPで返す() throws IOException {
        client.put(stub("add(long,long)"), ApiClient.json(Map.of("script", "'あ'\r\n")));
        client.put(stub("add(int,int)"), ApiClient.json(Map.of("script", "1")));
        client.put(stub("same(" + TargetService.Types.Same.class.getName() + ")"),
                ApiClient.json(Map.of("script", "null")));

        HttpResponse<byte[]> response = client.getBytes("/stub-archive");

        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(response.headers().firstValue("Content-Type")).contains("application/zip");
        assertThat(response.headers().firstValue("Content-Disposition"))
                .contains("attachment; filename=\"sidedoor-stubs.zip\"");
        assertThat(response.headers().firstValue("Content-Length")).contains(String.valueOf(response.body().length));
        assertThat(zipNames(response.body())).containsExactly(
                SERVICE + "/add(int,int).js=1",
                SERVICE + "/add(long,long).js='あ'\r\n",
                SERVICE + "/same(" + TargetService.Types.Same.class.getName() + ").js=null");
    }

    @Test
    void ZIPはclassNameで絞り込む() throws IOException {
        client.put(stub("add(int,int)"), ApiClient.json(Map.of("script", "1")));
        client.put(query("/stub", "className", TargetService.ItemRepository.class.getName(), "method", "plain"),
                ApiClient.json(Map.of("script", "null")));

        assertThat(zipNames(client.getBytes(query("/stub-archive", "className", SERVICE)).body()))
                .containsExactly(SERVICE + "/add(int,int).js=1");
        assertThat(zipNames(client.getBytes(query("/stub-archive", "className", "none.Missing")).body())).isEmpty();
    }

    @Test
    void スタブがなくても項目のないZIPを返す() throws IOException {
        HttpResponse<byte[]> response = client.getBytes("/stub-archive");

        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(response.headers().firstValue("Content-Type")).contains("application/zip");
        assertThat(zipNames(response.body())).isEmpty();
    }

    @Test
    void HEADは許可しないHTTPメソッドとして本文なしの405を返す() {
        Response head = new ApiClient(port, "/ctx").send("HEAD", "/sidedoor/v1/beans", null, null);
        assertThat(head.status()).isEqualTo(405);
        assertThat(head.body()).isEmpty();
        assertThat(head.headers().firstValue("Allow")).contains("GET");
    }

    @Test
    void requestスコープのBeanを呼び出せる() {
        Response response = client.post("/invocations",
                ApiClient.json(Map.of("className", TargetService.PerRequest.class.getName(), "method", "path")));
        assertThat(response.text("/value")).as(response.body()).isEqualTo("/ctx/sidedoor/v1/invocations");
    }

    @Test
    void 監査ログに操作と結果を記録する(CapturedOutput output) {
        invoke("add(long,long)", "[1,\n2]");
        invoke("throwing", null);
        client.put(stub("nothing"), "{\"script\":\"1\"}");
        client.delete(stub("nothing"));
        client.delete("/stubs");
        client.post("/invocations", "{\"className\":\"x\\r\\nINVOKE class=fake\",\"method\":\"a\"}");
        assertThat(output.getOut())
                .contains("INVOKE class=" + SERVICE + " method=add(long,long) result=RETURNED from=127.0.0.1")
                .contains("INVOKE class=" + SERVICE + " method=add(long,long) script=[1,\\u000a2]")
                .contains("method=throwing result=THREW")
                .contains("STUB_PUT class=" + SERVICE + " method=nothing result=OK")
                .contains("STUB_REMOVE class=" + SERVICE + " method=nothing result=removed:1")
                .contains("STUB_CLEAR class=- method=- result=removed:0")
                .contains("class=x\\u000d\\u000aINVOKE class=fake method=a result=CLASS_NOT_FOUND");
    }
}
