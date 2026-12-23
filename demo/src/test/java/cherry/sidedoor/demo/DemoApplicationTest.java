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

package cherry.sidedoor.demo;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestClient;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** 実際の HTTP で、組込みと同梱のサンプルを確かめる。 */
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
class DemoApplicationTest {

    private static final String SERVICE = "cherry.sidedoor.demo.SampleService";

    private static final String STUB = "/sidedoor/v1/stub?className={className}&method={method}";

    private final JsonMapper mapper = JsonMapper.builder().build();

    @LocalServerPort
    private int port;

    private RestClient client;

    @BeforeEach
    void setUp() {
        client = RestClient.create("http://localhost:" + port);
        client.delete().uri("/sidedoor/v1/stubs").retrieve().toBodilessEntity();
    }

    private String get(String path) {
        return client.get().uri(path).retrieve().body(String.class);
    }

    private JsonNode invoke(String method, String script) {
        return mapper.readTree(client.post().uri("/sidedoor/v1/invocations").contentType(MediaType.APPLICATION_JSON)
                .body(Map.of("className", SERVICE, "method", method, "script", script))
                .retrieve().body(String.class));
    }

    private void putStub(String method, String script) {
        client.put().uri(STUB, SERVICE, method).contentType(MediaType.APPLICATION_JSON)
                .body(Map.of("script", script)).retrieve().toBodilessEntity();
    }

    @Test
    void 登録と解除に応じて公開APIの応答が変わる() {
        String path = "/api/sample/stubbed1/int?p1=1000&p2=234";
        assertThat(get(path)).isEqualTo("1234");
        putStub("toBeStubbed1(Integer,Integer)", "9999");
        assertThat(get(path)).isEqualTo("9999");
        assertThat(get("/api/sample/stubbed1/decimal?p1=1.10&p2=2.20")).isEqualTo("3.30");
        client.delete().uri(STUB, SERVICE, "toBeStubbed1(Integer,Integer)").retrieve().toBodilessEntity();
        assertThat(get(path)).isEqualTo("1234");
    }

    @Test
    void 日付と時刻を受け取る公開API() {
        assertThat(get("/api/sample/stubbed2?p1=2026-12-23&p2=12:34:56")).isEqualTo("\"2026-12-23T12:34:56\"");
    }

    static Stream<Path> invokeSamples() throws IOException {
        try (Stream<Path> files = Files.walk(Path.of("invoke-samples"))) {
            List<Path> scripts = files.filter(Files::isRegularFile).sorted().toList();
            return scripts.stream();
        }
    }

    @ParameterizedTest
    @MethodSource("invokeSamples")
    void 呼出しのサンプルは全件が成功する(Path file) throws IOException {
        assertThat(file.getParent().getFileName()).hasToString(SERVICE);
        assertThat(file.getFileName().toString()).endsWith(".js").doesNotStartWith("toBeInvoked7");
        JsonNode response = invoke(file.getFileName().toString().replaceFirst("\\.js$", ""), Files.readString(file));
        assertThat(response.get("outcome").stringValue()).isEqualTo("RETURNED");
        assertThat(response.has("serializationError")).isFalse();
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', textBlock = """
            toBeInvoked0            |                                                      | null
            toBeInvoked1            | [1, 2]                                               | 3
            toBeInvoked2            | [1, null]                                            | null
            toBeInvoked3            | ['2026-12-23', '12:34']                              | "2026-12-23T12:34:00"
            toBeInvoked4            | [{val1: 1, val2: 2}, {val1: 3}]                      | {"val1":4,"val2":null}
            toBeInvoked5            | [{val1: {val1: 1}}, {val1: {val1: 2, val2: 3}}]      | {"val1":{"val1":3,"val2":null},"val2":null}
            toBeInvoked6(long,long) | [1, 2]                                               | -1
            toBeInvoked6(int,int)   | [1, 2]                                               | 1
            """)
    void サンプルのメソッドを呼び出せる(String method, String script, String expected) {
        assertThat(invoke(method, script == null ? "" : script).get("value").toString()).isEqualTo(expected);
    }

    @Test
    void 呼び出したメソッドの例外は原因とともに返る() {
        JsonNode response = invoke("toBeInvoked7", "'だめ'");
        assertThat(response.get("outcome").stringValue()).isEqualTo("THREW");
        assertThat(response.at("/exception/type").stringValue()).isEqualTo("java.lang.IllegalStateException");
        assertThat(response.at("/exception/message").stringValue()).isEqualTo("だめ");
        assertThat(response.at("/exception/cause/message").stringValue()).isEqualTo("原因: だめ");
    }

    @Test
    void オーバーロードを区別しなければエラーになる() {
        assertThatExceptionOfType(HttpClientErrorException.Conflict.class)
                .isThrownBy(() -> invoke("toBeInvoked6", "[1, 2]"))
                .withMessageContaining("METHOD_AMBIGUOUS");
    }

    @Test
    void 未定義のパスと許可しないメソッドはAPIのエラーになる() {
        for (String path : List.of("/sidedoor", "/sidedoor/v1", "/sidedoor/v1/none", "/sidedoor/v1/stubs/")) {
            assertThatExceptionOfType(HttpClientErrorException.NotFound.class).as(path).isThrownBy(() -> get(path))
                    .satisfies(e -> assertThat(mapper.readTree(e.getResponseBodyAsString()).get("code").asString())
                            .isEqualTo("PATH_NOT_FOUND"));
        }
        assertThatExceptionOfType(HttpClientErrorException.MethodNotAllowed.class)
                .isThrownBy(() -> client.post().uri("/sidedoor/v1/stubs").retrieve().toBodilessEntity())
                .satisfies(e -> {
                    assertThat(e.getResponseHeaders().getAllow())
                            .containsExactlyInAnyOrder(HttpMethod.GET, HttpMethod.DELETE);
                    assertThat(mapper.readTree(e.getResponseBodyAsString()).get("code").asString())
                            .isEqualTo("HTTP_METHOD_NOT_ALLOWED");
                });
    }

    @Test
    void 既定では起動時にスタブを登録しない(@Autowired ObjectProvider<StubLoader> stubLoader) {
        assertThat(stubLoader.getIfAvailable()).isNull();
    }
}
