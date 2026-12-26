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

package cherry.sidedoor.console;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.http.HttpResponse;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/** 認証なし・共有キーありの構成で、中継の振る舞いを確認する。 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "sidedoor.api.key=s3cret", "sidedoor.console.read-timeout=1s"})
class RelayTest {

    static final FakeBackend BACKEND;

    static {
        try {
            BACKEND = new FakeBackend();
        } catch (java.io.IOException e) {
            throw new IllegalStateException(e);
        }
    }

    @DynamicPropertySource
    static void props(DynamicPropertyRegistry r) {
        // コンテキストパスと末尾スラッシュ付き。
        r.add("sidedoor.console.backend-url", () -> "http://localhost:" + BACKEND.port() + "/app/");
    }

    @AfterAll
    static void stop() {
        BACKEND.close();
    }

    @LocalServerPort
    int port;

    private void assertSecurityHeaders(HttpResponse<?> r) {
        assertThat(r.headers().firstValue("X-Frame-Options")).contains("DENY");
        assertThat(r.headers().firstValue("X-Content-Type-Options")).contains("nosniff");
        assertThat(r.headers().firstValue("Referrer-Policy")).contains("no-referrer");
        assertThat(r.headers().firstValue("Content-Security-Policy").orElseThrow())
                .startsWith("default-src 'self';")
                .contains("script-src 'self';", "style-src 'self' 'unsafe-inline'", "frame-ancestors 'none'",
                        "base-uri 'none'", "form-action 'self'", "object-src 'none'");
    }

    @Test
    void バイナリの本文とContent_Typeを変えずに返す() throws Exception {
        var r = TestSupport.CLIENT.send(
                java.net.http.HttpRequest.newBuilder(java.net.URI.create("http://localhost:" + port + "/sidedoor/v1/binary"))
                        .GET().build(),
                HttpResponse.BodyHandlers.ofByteArray());
        assertThat(r.statusCode()).isEqualTo(200);
        assertThat(r.headers().firstValue("Content-Type")).contains("application/zip");
        assertThat(r.headers().firstValue("Cache-Control")).contains("no-store");
        assertThat(r.body()).isEqualTo(FakeBackend.BINARY);
        assertSecurityHeaders(r);
    }

    @Test
    void 生のパスとクエリを保存し_コンテキストパスを付け_必要なヘッダだけを渡す() throws Exception {
        String target = "/sidedoor/v1/stub?className=a.B&method=toBeStubbed1(Integer,Integer)&x=%5Bz%5D%2F%20%E3%81%82&e=";
        var r = TestSupport.send(port, "GET", target, null, "Accept", "application/json", "Cookie", "sid=1",
                "Authorization", "Bearer x", "X-Sidedoor-Api-Key", "forged", "X-Other", "1");
        assertThat(r.statusCode()).isEqualTo(200);
        assertThat(r.headers().firstValue("Content-Type")).contains("application/json;charset=UTF-8");
        assertThat(r.body()).isEqualTo("{\"ok\":true,\"echo\":0}");
        assertSecurityHeaders(r);

        var got = BACKEND.last();
        assertThat(got.method()).isEqualTo("GET");
        assertThat(got.rawUri()).isEqualTo("/app" + target);
        assertThat(got.header("Accept")).isEqualTo("application/json");
        assertThat(got.header("X-Sidedoor-Api-Key")).isEqualTo("s3cret");
        assertThat(got.headers().get("X-Sidedoor-Api-Key")).hasSize(1);
        assertThat(got.header("Authorization")).isNull();
        assertThat(got.header("Cookie")).isNull();
        assertThat(got.header("X-Other")).isNull();
        // HTTP/1.1 固定: Upgrade を送らない。
        assertThat(got.header("Upgrade")).isNull();
        assertThat(got.header("HTTP2-Settings")).isNull();
    }

    @Test
    void 本文とメソッドをそのまま渡す() throws Exception {
        String json = "{\"script\":\"1+1\",\"s\":\"日本語\"}";
        for (String m : new String[] {"POST", "PUT"}) {
            var r = TestSupport.send(port, m, "/sidedoor/v1/invoke", json, "Content-Type", "application/json");
            assertThat(r.statusCode()).isEqualTo(200);
            var got = BACKEND.last();
            assertThat(got.method()).isEqualTo(m);
            assertThat(got.body()).isEqualTo(json);
            assertThat(got.header("Content-Type")).isEqualTo("application/json");
        }
        var d = TestSupport.send(port, "DELETE", "/sidedoor/v1/stub?x=1", null);
        assertThat(BACKEND.last().method()).isEqualTo("DELETE");
        assertThat(d.statusCode()).isEqualTo(200);
    }

    @Test
    void 本文が空でないDELETEはフォーム形式でも本文が失われない() throws Exception {
        TestSupport.send(port, "DELETE", "/sidedoor/v1/x", "a=b&c=d", "Content-Type", "application/x-www-form-urlencoded");
        assertThat(BACKEND.last().body()).isEqualTo("a=b&c=d");
    }

    @Test
    void POSTとPUTはJSON以外を415にする() throws Exception {
        int before = BACKEND.received.size();
        for (String m : new String[] {"POST", "PUT"}) {
            for (String[] h : new String[][] {{}, {"Content-Type", "text/plain"},
                    {"Content-Type", "application/x-www-form-urlencoded"}, {"Content-Type", "application/jsonx"}}) {
                var r = TestSupport.send(port, m, "/sidedoor/v1/invoke", "{}", h);
                assertThat(r.statusCode()).as(m + String.join("", h)).isEqualTo(415);
                assertThat(r.body()).contains("\"code\":\"UNSUPPORTED_MEDIA_TYPE\"");
                assertSecurityHeaders(r);
            }
        }
        assertThat(BACKEND.received).hasSize(before);
        // charset 付きは通す。
        var ok = TestSupport.send(port, "POST", "/sidedoor/v1/invoke", "{}", "Content-Type", "application/json; charset=UTF-8");
        assertThat(ok.statusCode()).isEqualTo(200);
    }

    @Test
    void 対象アプリのエラーは本文ごとそのまま返す() throws Exception {
        var r = TestSupport.send(port, "GET", "/sidedoor/v1/notfound", null);
        assertThat(r.statusCode()).isEqualTo(404);
        assertThat(r.body()).isEqualTo("{\"code\":\"CLASS_NOT_FOUND\"}");
        assertThat(r.headers().firstValue("Content-Type")).contains("application/json;charset=UTF-8");
        assertSecurityHeaders(r);
    }

    @Test
    void リダイレクトは追わず_Locationなどは返さない() throws Exception {
        var r = TestSupport.send(port, "GET", "/sidedoor/v1/redirect", null);
        assertThat(r.statusCode()).isEqualTo(302);
        assertThat(r.body()).isEqualTo("moved");
        assertThat(r.headers().firstValue("Location")).isEmpty();
        assertThat(r.headers().firstValue("Set-Cookie")).isEmpty();
    }

    @Test
    void 対象アプリの401は502_BACKEND_UNAUTHORIZED() throws Exception {
        var r = TestSupport.send(port, "GET", "/sidedoor/v1/badkey", null);
        assertThat(r.statusCode()).isEqualTo(502);
        assertThat(r.body()).contains("\"code\":\"BACKEND_UNAUTHORIZED\"").contains("sidedoor.api.key");
        assertThat(r.headers().firstValue("Content-Type").orElseThrow()).startsWith("application/json");
        assertSecurityHeaders(r);
    }

    /** 対象アプリの Spring Security などが返した 401 で、共有キーを疑わせない。 */
    @Test
    void 共有キーの誤りでない401は_説明を分ける() throws Exception {
        var r = TestSupport.send(port, "GET", "/sidedoor/v1/unauth", null);
        assertThat(r.statusCode()).isEqualTo(502);
        assertThat(r.body()).contains("\"code\":\"BACKEND_UNAUTHORIZED\"").contains("/sidedoor/**")
                .doesNotContain("sidedoor.api.key");
    }

    @Test
    void 応答待ちの時間切れは504() throws Exception {
        var r = TestSupport.send(port, "GET", "/sidedoor/v1/slow", null);
        assertThat(r.statusCode()).isEqualTo(504);
        assertThat(r.body()).contains("\"code\":\"BACKEND_TIMEOUT\"");
        assertSecurityHeaders(r);
    }

    @Test
    void 本文の途中で止まっても全体の時間切れで504() throws Exception {
        long start = System.nanoTime();
        var r = TestSupport.send(port, "GET", "/sidedoor/v1/stall", null);
        assertThat(r.statusCode()).isEqualTo(504);
        assertThat(r.body()).contains("\"code\":\"BACKEND_TIMEOUT\"");
        assertThat(java.time.Duration.ofNanos(System.nanoTime() - start)).isLessThan(java.time.Duration.ofSeconds(4));
        assertSecurityHeaders(r);
    }

    @Test
    void 画面は毎回確認させ_assetsは長期キャッシュ_存在しないassetsは404でキャッシュさせない() throws Exception {
        for (String p : new String[] {"/", "/index.html"}) {
            var r = TestSupport.send(port, "GET", p, null);
            assertThat(r.statusCode()).as(p).isEqualTo(200);
            assertThat(r.headers().firstValue("Cache-Control")).as(p).contains("no-cache");
        }
        var a = TestSupport.send(port, "GET", "/assets/test-asset-abc123.js", null);
        assertThat(a.statusCode()).isEqualTo(200);
        assertThat(a.headers().firstValue("Cache-Control")).contains("max-age=31536000, public, immutable");
        var nf = TestSupport.send(port, "GET", "/assets/no-such-abc.js", null);
        assertThat(nf.statusCode()).isEqualTo(404);
        assertThat(nf.headers().firstValue("Cache-Control").orElse("")).doesNotContain("max-age=31536000").doesNotContain("immutable");
    }

    @Test
    void 応答の途中の切断は502() throws Exception {
        var r = TestSupport.send(port, "GET", "/sidedoor/v1/cut", null);
        assertThat(r.statusCode()).isEqualTo(502);
        assertThat(r.body()).contains("\"code\":\"BACKEND_UNAVAILABLE\"");
    }

    @Test
    void 上位参照は拒否され_静的ファイルも読めない() throws Exception {
        int before = BACKEND.received.size();
        for (String t : new String[] {"/../application.yml", "/sidedoor/../application.yml", "/sidedoor/%2e%2e/application.yml",
                "/static/../application.yml", "/%2e%2e/application.yml", "/sidedoor/v1/..%2f..%2fx", "/sidedoor/v1/%2e%2e/x"}) {
            String line = TestSupport.rawStatusLine(port, t);
            assertThat(line).as(t).matches("HTTP/1\\.1 (400|404) .*");
        }
        assertThat(TestSupport.rawResponse(port, "/sidedoor/../application.yml")).doesNotContain("server:");
        assertThat(BACKEND.received).hasSize(before);
    }

    @Test
    void 静的ファイルとエラーにもヘッダが付く() throws Exception {
        var ok = TestSupport.send(port, "GET", "/test-page.txt", null);
        assertThat(ok.statusCode()).isEqualTo(200);
        assertSecurityHeaders(ok);
        var nf = TestSupport.send(port, "GET", "/no-such-file", null);
        assertThat(nf.statusCode()).isEqualTo(404);
        assertSecurityHeaders(nf);
        assertThat(nf.body()).doesNotContain("trace").doesNotContain("Exception");
        // ファイアウォールが拒否した場合にも付く。
        var raw = TestSupport.rawResponse(port, "/sidedoor/../x");
        assertThat(raw).contains("X-Frame-Options: DENY", "Content-Security-Policy: default-src 'self'");
    }

    @Test
    void 利用者が0件なら認証なしで全許可() throws Exception {
        assertThat(TestSupport.send(port, "GET", "/test-page.txt", null).statusCode()).isEqualTo(200);
        assertThat(TestSupport.send(port, "GET", "/sidedoor/v1/x", null).statusCode()).isEqualTo(200);
    }

    @Test
    void CORSは許可しない() throws Exception {
        var r = TestSupport.send(port, "GET", "/test-page.txt", null, "Origin", "http://evil.example");
        assertThat(r.headers().firstValue("Access-Control-Allow-Origin")).isEmpty();
    }
}
