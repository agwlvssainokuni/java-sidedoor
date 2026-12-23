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

    @DynamicPropertySource
    static void props(DynamicPropertyRegistry r) throws Exception {
        int closed;
        try (var s = new java.net.ServerSocket(0)) {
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
                    "{\"code\":\"BACKEND_UNAVAILABLE\",\"message\":\"対象アプリへ接続できません\"}");
            assertThat(r.headers().firstValue("X-Frame-Options")).contains("DENY");
            assertThat(r.headers().firstValue("Content-Security-Policy")).isPresent();
        }
    }
}
