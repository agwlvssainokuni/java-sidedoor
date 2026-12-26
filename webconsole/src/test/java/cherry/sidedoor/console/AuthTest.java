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
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/** Basic 認証あり。平文・ハッシュ・紛らわしい平文の各パターンを確認する。 */
@ExtendWith(OutputCaptureExtension.class)
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class AuthTest {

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
        r.add("sidedoor.console.backend-url", () -> "http://localhost:" + BACKEND.port());
        r.add("sidedoor.console.users[0].username", () -> "plain");
        r.add("sidedoor.console.users[0].password", () -> "pässword");
        r.add("sidedoor.console.users[1].username", () -> "hashed");
        r.add("sidedoor.console.users[1].password", () -> "{bcrypt}" + new BCryptPasswordEncoder().encode("hpw"));
        // 接頭辞に見えるが未知の id: 平文として扱う。
        r.add("sidedoor.console.users[2].username", () -> "brace");
        r.add("sidedoor.console.users[2].password", () -> "{abc}pw");
        // 既知の id で始まる平文は {noop} を前置する。
        r.add("sidedoor.console.users[3].username", () -> "noop");
        r.add("sidedoor.console.users[3].password", () -> "{noop}{bcrypt}x");
        r.add("sidedoor.console.users[4].username", () -> "Mixed");
        r.add("sidedoor.console.users[4].password", () -> "mm");
    }

    @AfterAll
    static void stop() {
        BACKEND.close();
    }

    @LocalServerPort
    int port;

    private int status(String path, String auth) throws Exception {
        return auth == null ? TestSupport.send(port, "GET", path, null).statusCode()
                : TestSupport.send(port, "GET", path, null, "Authorization", auth).statusCode();
    }

    @Test
    void 認証なしは全パスで401() throws Exception {
        int before = BACKEND.received.size();
        for (String p : new String[] {"/test-page.txt", "/sidedoor/v1/x", "/console/target", "/no-such-file", "/error"}) {
            HttpResponse<String> r = TestSupport.send(port, "GET", p, null);
            assertThat(r.statusCode()).as(p).isEqualTo(401);
            assertThat(r.headers().firstValue("WWW-Authenticate").orElseThrow()).startsWith("Basic");
            assertThat(r.headers().firstValue("X-Frame-Options")).contains("DENY");
            assertThat(r.headers().firstValue("Content-Security-Policy").orElseThrow()).startsWith("default-src 'self'");
            assertThat(r.headers().firstValue("Set-Cookie")).isEmpty();
        }
        assertThat(BACKEND.received).hasSize(before);
    }

    @Test
    void 平文_ハッシュ_紛らわしい平文で認証できる() throws Exception {
        assertThat(status("/test-page.txt", TestSupport.basic("plain", "pässword"))).isEqualTo(200);
        assertThat(status("/test-page.txt", TestSupport.basic("hashed", "hpw"))).isEqualTo(200);
        assertThat(status("/test-page.txt", TestSupport.basic("brace", "{abc}pw"))).isEqualTo(200);
        assertThat(status("/test-page.txt", TestSupport.basic("noop", "{bcrypt}x"))).isEqualTo(200);
        assertThat(status("/test-page.txt", TestSupport.basic("Mixed", "mm"))).isEqualTo(200);
        assertThat(status("/sidedoor/v1/x", TestSupport.basic("plain", "pässword"))).isEqualTo(200);
    }

    @Test
    void HTMLを求める401と404でもログにエラーを出さない(CapturedOutput output) throws Exception {
        var r401 = TestSupport.send(port, "GET", "/test-page.txt", null, "Accept", "text/html");
        assertThat(r401.statusCode()).isEqualTo(401);
        var r404 = TestSupport.send(port, "GET", "/no-such-file", null, "Accept", "text/html,*/*;q=0.8",
                "Authorization", TestSupport.basic("plain", "pässword"));
        assertThat(r404.statusCode()).isEqualTo(404);
        assertThat(r404.headers().firstValue("Content-Security-Policy")).isPresent();
        assertThat(r404.body()).doesNotContain("Exception").doesNotContain("trace");
        assertThat(output.getAll()).doesNotContain("ERROR").doesNotContain("Circular view path");
    }

    @Test
    void 誤りは401() throws Exception {
        assertThat(status("/test-page.txt", TestSupport.basic("plain", "wrong"))).isEqualTo(401);
        assertThat(status("/test-page.txt", TestSupport.basic("plain", "pässwor"))).isEqualTo(401);
        assertThat(status("/test-page.txt", TestSupport.basic("plain", "pässword2"))).isEqualTo(401);
        assertThat(status("/test-page.txt", TestSupport.basic("hashed", "{bcrypt}hpw"))).isEqualTo(401);
        assertThat(status("/test-page.txt", TestSupport.basic("hashed", "wrong"))).isEqualTo(401);
        assertThat(status("/test-page.txt", TestSupport.basic("brace", "pw"))).isEqualTo(401);
        assertThat(status("/test-page.txt", TestSupport.basic("noop", "x"))).isEqualTo(401);
        assertThat(status("/test-page.txt", TestSupport.basic("nobody", "x"))).isEqualTo(401);
        // 利用者名は大文字小文字を区別する。
        assertThat(status("/test-page.txt", TestSupport.basic("mixed", "mm"))).isEqualTo(401);
        assertThat(status("/test-page.txt", "Bearer abc")).isEqualTo(401);
    }

    @Test
    void 認証済みの中継でもAuthorizationは対象アプリへ渡らず_セッションを作らない() throws Exception {
        var r = TestSupport.send(port, "GET", "/sidedoor/v1/x", null, "Authorization", TestSupport.basic("plain", "pässword"));
        assertThat(r.statusCode()).isEqualTo(200);
        assertThat(BACKEND.last().header("Authorization")).isNull();
        assertThat(r.headers().firstValue("Set-Cookie")).isEmpty();
    }

    @Test
    void 認証済みの中継エラー_502と404にもヘッダが付く(CapturedOutput output) throws Exception {
        String auth = TestSupport.basic("plain", "pässword");
        // 中継エラー: 対象アプリの 401 は 502 BACKEND_UNAUTHORIZED になる。
        var relayErr = TestSupport.send(port, "GET", "/sidedoor/v1/unauth", null, "Authorization", auth);
        assertThat(relayErr.statusCode()).isEqualTo(502);
        assertThat(relayErr.body()).contains("BACKEND_UNAUTHORIZED");
        assertThat(relayErr.headers().firstValue("X-Frame-Options")).contains("DENY");
        assertThat(relayErr.headers().firstValue("Content-Security-Policy")).isPresent();
        var r = TestSupport.send(port, "GET", "/no-such-file", null, "Authorization", auth);
        assertThat(r.statusCode()).isEqualTo(404);
        assertThat(r.headers().firstValue("X-Content-Type-Options")).contains("nosniff");
        // ログイン・ログアウトの経路はない。
        assertThat(status("/login", TestSupport.basic("plain", "pässword"))).isEqualTo(404);
        assertThat(TestSupport.send(port, "POST", "/logout", null, "Authorization", TestSupport.basic("plain", "pässword")).statusCode())
                .isNotEqualTo(302);
    }
}
