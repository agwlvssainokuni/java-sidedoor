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

import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.core.Ordered;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.UrlBasedCorsConfigurationSource;
import org.springframework.web.filter.CorsFilter;

import cherry.sidedoor.web.ApiClient.Response;

/** 対象アプリが、すべてのオリジンに CORS を許可していても拒否する。 */
class CrossOriginTest {

    private static final String BODY = "{\"className\":\"" + TargetService.class.getName()
            + "\",\"method\":\"nothing\"}";

    private static Response post(int port, String... headers) {
        return new ApiClient(port, "").send("POST", "/sidedoor/v1/invocations", "application/json", BODY, headers);
    }

    private static void assertRejected(Response response) {
        assertThat(response.status()).as(response.body()).isEqualTo(403);
        assertThat(response.text("/code")).isEqualTo("CROSS_ORIGIN");
        assertThat(response.headers().map()).doesNotContainKey("access-control-allow-origin");
    }

    /** {@code addMapping("/**").allowedOrigins("*")} を設定した対象アプリ。 */
    @Nested
    @SpringBootTest(classes = TargetApplication.class, webEnvironment = WebEnvironment.RANDOM_PORT)
    class MVCの設定で許可する対象アプリ {

        @LocalServerPort
        private int port;

        @ParameterizedTest
        @CsvSource({ "Sec-Fetch-Site, cross-site", "Sec-Fetch-Site, same-site", "Sec-Fetch-Site, unknown",
                "Origin, http://evil.example", "Origin, null", "Origin, http://localhost:1", "Origin, https://localhost",
                "Origin, ':'" })
        void 別オリジンからの要求を拒否する(String header, String value) {
            assertRejected(post(port, header, value));
        }

        @Test
        void 取得と解除も拒否する() {
            ApiClient client = new ApiClient(port, "/sidedoor/v1");
            assertRejected(client.send("GET", "/stubs", null, null, "Origin", "http://evil.example"));
            assertRejected(client.send("DELETE", "/stubs", null, null, "Sec-Fetch-Site", "cross-site"));
        }

        @Test
        void 同じオリジンとブラウザ以外からの要求は受け付ける() {
            assertThat(post(port).status()).isEqualTo(200);
            assertThat(post(port, "Origin", "http://localhost:" + port).status()).isEqualTo(200);
            assertThat(post(port, "Sec-Fetch-Site", "same-origin").status()).isEqualTo(200);
            assertThat(post(port, "Sec-Fetch-Site", "none").status()).isEqualTo(200);
        }

        @Test
        void ブラウザの判定をOriginより優先する() {
            // リバースプロキシの後ろでは、Origin が対象アプリから見た要求先と異なることがある。
            assertThat(post(port, "Sec-Fetch-Site", "same-origin", "Origin", "https://proxy.example").status())
                    .isEqualTo(200);
            assertRejected(post(port, "Sec-Fetch-Site", "cross-site", "Origin", "http://localhost:" + port));
        }

        @Test
        void プリフライトを許可しない() {
            assertRejected(preflight(port));
        }
    }

    @Nested
    @SpringBootTest(classes = TargetApplication.class, webEnvironment = WebEnvironment.RANDOM_PORT)
    @Import(PermissiveCorsFilter.class)
    class CorsFilterで許可する対象アプリ {

        @LocalServerPort
        private int port;

        @Test
        void 別オリジンからの要求とプリフライトを拒否する() {
            assertRejected(post(port, "Origin", "http://evil.example"));
            assertRejected(preflight(port));
        }
    }

    private static Response preflight(int port) {
        return new ApiClient(port, "").send("OPTIONS", "/sidedoor/v1/invocations", null, null, "Origin",
                "http://evil.example", "Access-Control-Request-Method", "POST", "Access-Control-Request-Headers",
                "content-type");
    }

    @TestConfiguration
    static class PermissiveCorsFilter {

        @Bean
        FilterRegistrationBean<CorsFilter> corsFilter() {
            CorsConfiguration configuration = new CorsConfiguration().applyPermitDefaultValues();
            UrlBasedCorsConfigurationSource source = new UrlBasedCorsConfigurationSource();
            source.registerCorsConfiguration("/**", configuration);
            FilterRegistrationBean<CorsFilter> registration = new FilterRegistrationBean<>(new CorsFilter(source));
            registration.setOrder(Ordered.HIGHEST_PRECEDENCE + 100);
            return registration;
        }
    }
}
