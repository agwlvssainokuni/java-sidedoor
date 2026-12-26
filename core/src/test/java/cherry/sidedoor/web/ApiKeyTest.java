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
        void ZIPの取得でもキーを検証する() {
            String path = "/sidedoor/v1/stub-archive";
            Response ok = get(port, path, "X-Sidedoor-Api-Key", "secret");
            assertThat(ok.status()).isEqualTo(200);
            assertUnauthorized(get(port, path, "X-Sidedoor-Api-Key", null));
            assertUnauthorized(get(port, path, "X-Sidedoor-Api-Key", "secret2"));
        }

        @Test
        void 存在しないパスでもキーを検証する() {
            for (String path : new String[] { "/sidedoor", "/sidedoor/none", "/sidedoor/v1/stubs/" }) {
                assertUnauthorized(get(port, path, "X-Sidedoor-Api-Key", null));
                assertUnauthorized(get(port, path, "X-Sidedoor-Api-Key", "secret2"));
            }
        }

        @Test
        void 許可しないHTTPメソッドでもキーを検証する() {
            for (String method : new String[] { "GET", "PUT", "DELETE", "HEAD", "OPTIONS" }) {
                Response response = new ApiClient(port, "").send(method, "/sidedoor/v1/invocations", null, null);
                assertThat(response.status()).as(method).isEqualTo(401);
                if (!method.equals("HEAD")) {
                    assertThat(response.text("/code")).as(method).isEqualTo("UNAUTHORIZED");
                }
            }
        }

        @Test
        void 対象アプリの中で転送された要求でもキーを検証する() {
            assertUnauthorized(new ApiClient(port, "").send("GET", "/forward", null, null, "API-Version", "1",
                    "X-User", "a"));
        }

        @Test
        void 対象アプリの中で転送された未定義のパスと許可しないHTTPメソッドでもキーを検証する() {
            for (String path : new String[] { "/forward-none", "/forward-method" }) {
                assertUnauthorized(new ApiClient(port, "").send("GET", path, null, null, "API-Version", "1", "X-User",
                        "a"));
            }
        }

        @Test
        void 対象アプリのパスには影響しない() {
            assertThat(new ApiClient(port, "").send("GET", "/app", null, null, "API-Version", "1", "X-User", "a")
                    .status()).isEqualTo(200);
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

    /** 対象アプリがパスに接頭辞を付けても、API のパスは変わらず、別のパスから入ることもできない。 */
    @Nested
    @SpringBootTest(classes = TargetApplication.class, webEnvironment = WebEnvironment.RANDOM_PORT, properties = {
            "sidedoor.api.key=secret", "spring.mvc.servlet.path=/mvc" })
    @Import(PathPrefix.class)
    class パスに接頭辞を付ける対象アプリ {

        @LocalServerPort
        private int port;

        @Test
        void APIのパスは変わらない() {
            assertThat(get(port, "/sidedoor/v1/stubs", "X-Sidedoor-Api-Key", "secret").status()).isEqualTo(200);
            assertUnauthorized(get(port, "/sidedoor/v1/stubs", "X-Sidedoor-Api-Key", null));
            for (String prefix : new String[] { "/api", "/mvc", "/mvc/api" }) {
                assertThat(new ApiClient(port, prefix).send("GET", "/sidedoor/v1/stubs", null, null, "API-Version",
                        "1", "X-User", "a").body()).doesNotContain("stubs\"");
            }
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
