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
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/** 対象アプリが停止しているとき。 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class UnavailableTest {

    private static int closed;

    @DynamicPropertySource
    static void props(DynamicPropertyRegistry r) throws Exception {
        // 127.0.0.1 で空いているポートを得る(全アドレスで得ると、127.0.0.1 では別のプロセスが使っていることがある)。
        try (var s = new java.net.ServerSocket(0, 0, java.net.InetAddress.getLoopbackAddress())) {
            closed = s.getLocalPort();
        }
        int port = closed;
        r.add("sidedoor.console.backend-url", () -> "http://localhost:" + port);
    }

    @LocalServerPort
    int port;

    @Test
    void 接続できなければ502_BACKEND_UNAVAILABLE() throws Exception {
        for (String m : new String[] {"GET", "DELETE"}) {
            HttpResponse<String> r = TestSupport.send(port, m, "/sidedoor/v1/x", null);
            assertThat(r.statusCode()).isEqualTo(502);
            assertThat(r.headers().firstValue("Content-Type").orElseThrow()).startsWith("application/json");
            assertThat(r.body()).isEqualTo(
                    "{\"code\":\"BACKEND_UNAVAILABLE\",\"message\":\"対象アプリへ接続できません: http://localhost:" + closed + "\"}");
            assertThat(r.headers().firstValue("X-Frame-Options")).contains("DENY");
            assertThat(r.headers().firstValue("Content-Security-Policy")).isPresent();
        }
    }

    /** 対象アプリが止まっていても、どこにつなごうとしているかは分かる。 */
    @Test
    void 接続先を示す() throws Exception {
        HttpResponse<String> r = TestSupport.send(port, "GET", "/console/target", null);
        assertThat(r.statusCode()).isEqualTo(200);
        assertThat(r.body()).isEqualTo("{\"url\":\"http://localhost:" + closed + "\"}");
        assertThat(r.headers().firstValue("Cache-Control")).contains("no-store");
    }
}
