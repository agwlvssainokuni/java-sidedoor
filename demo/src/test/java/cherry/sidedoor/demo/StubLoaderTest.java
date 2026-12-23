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

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.stream.Stream;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.boot.test.context.TestComponent;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.boot.web.server.servlet.context.ServletWebServerInitializedEvent;
import org.springframework.context.ApplicationListener;
import org.springframework.context.annotation.Import;
import org.springframework.web.client.RestClient;

import cherry.sidedoor.stub.StubRegistry;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** 起動直後から効くよう、要求を受け付け始める前に登録する。 */
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT, properties = "demo.stub-loader.enabled=true")
@Import(StubLoaderTest.StartRecorder.class)
class StubLoaderTest {

    /** Web サーバが受付を始めた時点の、登録済みのスタブの件数を記録する。 */
    @TestComponent
    static class StartRecorder implements ApplicationListener<ServletWebServerInitializedEvent> {

        private final StubRegistry stubRegistry;

        private int stubsAtStart = -1;

        StartRecorder(StubRegistry stubRegistry) {
            this.stubRegistry = stubRegistry;
        }

        @Override
        public void onApplicationEvent(ServletWebServerInitializedEvent event) {
            stubsAtStart = stubRegistry.list(null).size();
        }
    }

    @Autowired
    private StartRecorder startRecorder;

    @LocalServerPort
    private int port;

    private RestClient client;

    @BeforeEach
    void setUp() {
        client = RestClient.create("http://localhost:" + port);
    }

    private String get(String path) {
        return client.get().uri(path).retrieve().body(String.class);
    }

    @Test
    void 起動時にサンプルのスタブが全件登録される() throws IOException {
        JsonNode stubs = JsonMapper.builder().build().readTree(get("/sidedoor/v1/stubs")).get("stubs");
        assertThat(stubs).extracting(stub -> stub.get("method").stringValue()).containsExactly(
                "toBeStubbed1(java.lang.Integer,java.lang.Integer)",
                "toBeStubbed1(java.math.BigDecimal,java.math.BigDecimal)",
                "toBeStubbed2(java.time.LocalDate,java.time.LocalTime)");
        try (Stream<Path> files = Files.walk(Path.of("stub-samples"))) {
            assertThat(files.filter(Files::isRegularFile)).hasSize(stubs.size());
        }
    }

    @Test
    void Webサーバが受付を始めた時点で登録済みである() {
        assertThat(startRecorder.stubsAtStart).isEqualTo(3);
    }

    @Test
    void 登録されたスタブが効く() {
        assertThat(get("/api/sample/stubbed1/int?p1=1000&p2=234")).isEqualTo("9999");
        assertThat(get("/api/sample/stubbed1/decimal?p1=1.5&p2=2")).isEqualTo("3.0");
        assertThat(get("/api/sample/stubbed2?p1=2026-12-23&p2=12:34:56")).isEqualTo("\"2001-02-03T04:05:06\"");
    }
}
