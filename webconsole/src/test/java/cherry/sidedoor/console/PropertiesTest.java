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
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.test.context.ConfigDataApplicationContextInitializer;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.annotation.Configuration;

/** 設定の検証と、利用者 0 件のときの起動。 */
@ExtendWith(OutputCaptureExtension.class)
class PropertiesTest {

    @Configuration(proxyBeanMethods = false)
    @EnableConfigurationProperties({ApiProperties.class, ConsoleProperties.class})
    static class Props {
    }

    private final ApplicationContextRunner runner = new ApplicationContextRunner().withUserConfiguration(Props.class);

    @Test
    void 既定値() {
        runner.run(c -> {
            assertThat(c).hasNotFailed();
            var api = c.getBean(ApiProperties.class);
            assertThat(api.key()).isNull();
            assertThat(api.header()).isEqualTo("X-Sidedoor-Api-Key");
            var con = c.getBean(ConsoleProperties.class);
            assertThat(con.backendUrl()).isEqualTo("http://localhost:8080");
            assertThat(con.connectTimeout()).isEqualTo(Duration.ofSeconds(5));
            assertThat(con.readTimeout()).isEqualTo(Duration.ofMinutes(5));
            assertThat(con.users()).isEmpty();
        });
    }

    @Test
    void 待受けの既定は手元のマシンだけで引数で広げられる() {
        runner.withInitializer(new ConfigDataApplicationContextInitializer()).run(c -> {
            assertThat(c.getEnvironment().getProperty("server.address")).isEqualTo("127.0.0.1");
            assertThat(c.getEnvironment().getProperty("server.port")).isEqualTo("9090");
        });
        runner.withInitializer(new ConfigDataApplicationContextInitializer())
                .withPropertyValues("server.address=0.0.0.0")
                .run(c -> assertThat(c.getEnvironment().getProperty("server.address")).isEqualTo("0.0.0.0"));
    }

    @Test
    void 共有キーが空白のみなら起動失敗() {
        for (String v : new String[] {"", " ", "   ", "\t"}) {
            runner.withPropertyValues("sidedoor.api.key=" + v).run(c -> assertThat(c).hasFailed());
        }
        runner.withPropertyValues("sidedoor.api.key=abc").run(c -> assertThat(c).hasNotFailed());
        runner.withPropertyValues("sidedoor.api.key=a\nb").run(c -> assertThat(c).hasFailed());
        runner.withPropertyValues("sidedoor.api.header= ").run(c -> assertThat(c).hasFailed());
        runner.withPropertyValues("sidedoor.api.header=bad name", "sidedoor.api.key=k").run(c -> assertThat(c).hasFailed());
    }

    @Test
    void 共有キーはASCIIの印字可能文字だけ() {
        for (String v : new String[] {"ké", "鍵", "a\u007fb", "a\tb", "a\u0001b"}) {
            runner.withPropertyValues("sidedoor.api.key=" + v).run(c -> assertThat(c).as(v).hasFailed());
        }
        runner.withPropertyValues("sidedoor.api.key=Az09 !\"#$%&'()*+,-./:;<=>?@[\\]^_`{|}~").run(c -> assertThat(c).hasNotFailed());
    }

    @Test
    void backendUrlのポート範囲とuserinfo() {
        for (String v : new String[] {"http://h:99999", "http://h:65536", "http://user:pass@h:8080", "http://user@h"}) {
            runner.withPropertyValues("sidedoor.console.backend-url=" + v).run(c -> assertThat(c).as(v).hasFailed());
        }
        runner.withPropertyValues("sidedoor.console.backend-url=http://h:65535").run(c -> assertThat(c).hasNotFailed());
    }

    @Test
    void エラーに_userinfoを出さない(CapturedOutput output) {
        assertThatThrownBy(() -> new ConsoleProperties("http://user:s3cretpw@h:8080", Duration.ofSeconds(1), Duration.ofSeconds(1), List.of()))
                .satisfies(e -> {
                    for (Throwable t = e; t != null; t = t.getCause()) {
                        assertThat(String.valueOf(t.getMessage())).doesNotContain("s3cretpw");
                    }
                });
        assertThatThrownBy(() -> new SpringApplicationBuilder(ConsoleApplication.class).web(WebApplicationType.SERVLET)
                .run("--server.port=0", "--sidedoor.console.backend-url=http://user:s3cretpw@h:99999").close());
        // 構文自体が不正な場合(URI の例外は入力を含む)。
        assertThatThrownBy(() -> new ConsoleProperties("http://user:s3cretpw@h:80 80", Duration.ofSeconds(1), Duration.ofSeconds(1), List.of()))
                .satisfies(e -> {
                    for (Throwable t = e; t != null; t = t.getCause()) {
                        assertThat(String.valueOf(t.getMessage())).doesNotContain("s3cretpw");
                    }
                });
        assertThat(output.getAll()).doesNotContain("s3cretpw");
    }

    @Test
    void backendUrlの検証() {
        for (String v : new String[] {"localhost:8080", "//localhost", "ftp://h", "http://", "http://h?x=1", "http://h#f", "http://h:99999x", "  "}) {
            runner.withPropertyValues("sidedoor.console.backend-url=" + v).run(c -> assertThat(c).as(v).hasFailed());
        }
        runner.withPropertyValues("sidedoor.console.backend-url=https://h:8443/app/").run(c -> assertThat(c).hasNotFailed());
        assertThat(new ConsoleProperties("http://h:1/app//", Duration.ofSeconds(1), Duration.ofSeconds(1), List.of()).backendBase())
                .isEqualTo("http://h:1/app");
        assertThat(new ConsoleProperties("http://h:1/", Duration.ofSeconds(1), Duration.ofSeconds(1), List.of()).backendBase())
                .isEqualTo("http://h:1");
    }

    @Test
    void 時間切れは正の値() {
        runner.withPropertyValues("sidedoor.console.connect-timeout=0s").run(c -> assertThat(c).hasFailed());
        runner.withPropertyValues("sidedoor.console.read-timeout=-1s").run(c -> assertThat(c).hasFailed());
    }

    @Test
    void 利用者の検証() {
        runner.withPropertyValues("sidedoor.console.users[0].username=a", "sidedoor.console.users[0].password=p")
                .run(c -> assertThat(c.getBean(ConsoleProperties.class).users()).hasSize(1));
        runner.withPropertyValues("sidedoor.console.users[0].username= ", "sidedoor.console.users[0].password=p")
                .run(c -> assertThat(c).hasFailed());
        runner.withPropertyValues("sidedoor.console.users[0].username=a", "sidedoor.console.users[0].password= ")
                .run(c -> assertThat(c).hasFailed());
        runner.withPropertyValues("sidedoor.console.users[0].username=a")
                .run(c -> assertThat(c).hasFailed());
        runner.withPropertyValues("sidedoor.console.users[0].username=a", "sidedoor.console.users[0].password=p",
                "sidedoor.console.users[1].username=a", "sidedoor.console.users[1].password=q")
                .run(c -> assertThat(c).hasFailed());
        assertThatThrownBy(() -> new ConsoleProperties("http://h", Duration.ofSeconds(1), Duration.ofSeconds(1),
                List.of(new ConsoleProperties.User("a", "x"), new ConsoleProperties.User("a", "y"))))
                .hasMessageContaining("重複");
        assertThat(new ConsoleProperties.User("a", "secret").toString()).doesNotContain("secret");
    }

    @Test
    void 利用者0件の起動でパスワードを自動生成してログに出さない(CapturedOutput output) {
        try (var ctx = new SpringApplicationBuilder(ConsoleApplication.class).web(WebApplicationType.SERVLET)
                .run("--server.port=0", "--spring.main.banner-mode=off")) {
            assertThat(ctx.getBean(ConsoleProperties.class).users()).isEmpty();
        }
        assertThat(output.getAll()).doesNotContain("generated security password").doesNotContain("Using generated");
    }

    @Test
    void 設定が不正ならアプリは起動しない() {
        assertThatThrownBy(() -> new SpringApplicationBuilder(ConsoleApplication.class).web(WebApplicationType.SERVLET)
                .run("--server.port=0", "--sidedoor.api.key= ").close()).isNotNull();
    }
}
