package cherry.sidedoor.web;

import static org.assertj.core.api.Assertions.assertThat;

import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.web.servlet.config.annotation.PathMatchConfigurer;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

import cherry.sidedoor.web.ApiClient.Response;

class ApiKeyTest {

    private static Response get(int port, String path, String header, @Nullable String key) {
        ApiClient client = new ApiClient(port, path);
        return key == null ? client.get("") : client.send("GET", "", null, null, header, key);
    }

    private static void assertUnauthorized(Response response) {
        assertThat(response.status()).isEqualTo(401);
        assertThat(response.contentType()).startsWith("application/json");
        assertThat(response.text("/code")).isEqualTo("UNAUTHORIZED");
    }

    @Nested
    @SpringBootTest(classes = TargetApplication.class, webEnvironment = WebEnvironment.RANDOM_PORT, properties = "sidedoor.api.key=secret")
    class 既定のヘッダ {

        @LocalServerPort
        private int port;

        @Test
        void キーが一致する要求だけを受け付ける() {
            String path = "/sidedoor/v1/stubs";
            assertThat(get(port, path, "X-Sidedoor-Api-Key", "secret").status()).isEqualTo(200);
            assertUnauthorized(get(port, path, "X-Sidedoor-Api-Key", null));
            assertUnauthorized(get(port, path, "X-Sidedoor-Api-Key", "secret2"));
            assertUnauthorized(get(port, path, "X-Sidedoor-Api-Key", "Secret"));
            assertUnauthorized(get(port, path, "X-Other", "secret"));
        }

        @Test
        void 存在しないパスでもキーを検証する() {
            assertUnauthorized(get(port, "/sidedoor/none", "X-Sidedoor-Api-Key", null));
        }

        @Test
        void 対象アプリのパスには影響しない() {
            assertThat(get(port, "/app", "X-Sidedoor-Api-Key", null).status()).isEqualTo(200);
        }
    }

    @Nested
    @SpringBootTest(classes = TargetApplication.class, webEnvironment = WebEnvironment.RANDOM_PORT, properties = {
            "sidedoor.api.key=false", "sidedoor.api.header=X-Custom" })
    class 変更したヘッダ {

        @LocalServerPort
        private int port;

        @Test
        void キーの値がfalseでも保護される() {
            assertThat(get(port, "/sidedoor/v1/stubs", "X-Custom", "false").status()).isEqualTo(200);
            assertUnauthorized(get(port, "/sidedoor/v1/stubs", "X-Custom", null));
            assertUnauthorized(get(port, "/sidedoor/v1/stubs", "X-Sidedoor-Api-Key", "false"));
        }
    }

    @Nested
    @SpringBootTest(classes = TargetApplication.class, webEnvironment = WebEnvironment.RANDOM_PORT, properties = "sidedoor.api.key=secret")
    @Import(PathPrefix.class)
    class パスに接頭辞を付ける対象アプリ {

        @LocalServerPort
        private int port;

        @Test
        void フィルタの範囲の外で公開されても保護される() {
            assertThat(get(port, "/api/sidedoor/v1/stubs", "X-Sidedoor-Api-Key", "secret").status()).isEqualTo(200);
            assertUnauthorized(get(port, "/api/sidedoor/v1/stubs", "X-Sidedoor-Api-Key", null));
        }
    }

    @TestConfiguration
    static class PathPrefix {

        @Bean
        WebMvcConfigurer pathPrefix() {
            return new WebMvcConfigurer() {
                @Override
                public void configurePathMatch(PathMatchConfigurer configurer) {
                    configurer.addPathPrefix("/api", type -> true);
                }
            };
        }
    }
}
