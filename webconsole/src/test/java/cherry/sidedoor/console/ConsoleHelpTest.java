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

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.ConfigDataApplicationContextInitializer;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Configuration;

/** --help と --version の判定と、使い方に書いた既定値が実際の既定値とずれないこと。 */
class ConsoleHelpTest {

    @Configuration(proxyBeanMethods = false)
    @EnableConfigurationProperties({ApiProperties.class, ConsoleProperties.class})
    static class Props {
    }

    private static String show(String... args) {
        var bytes = new ByteArrayOutputStream();
        boolean shown = ConsoleApplication.showInfo(args, new PrintStream(bytes, false, StandardCharsets.UTF_8));
        String text = bytes.toString(StandardCharsets.UTF_8);
        assertThat(shown).isEqualTo(!text.isEmpty());
        return text;
    }

    @Test
    void ふつうの引数では何も出さずサーバを起動する側に進む() {
        assertThat(show()).isEmpty();
        assertThat(show("--server.port=0", "--sidedoor.console.backend-url=http://x")).isEmpty();
        assertThat(show("--helpful", "-help", "--versions")).isEmpty();
    }

    @Test
    void 引数のどこにあってもヘルプを出す() {
        assertThat(show("--help")).isEqualTo(ConsoleApplication.USAGE);
        assertThat(show("-h")).isEqualTo(ConsoleApplication.USAGE);
        assertThat(show("--server.port=0", "--help")).isEqualTo(ConsoleApplication.USAGE);
    }

    @Test
    void 版を出す() {
        // テストはクラスのディレクトリから動くので、版は分からない。
        assertThat(show("--version")).isEqualTo("java-sidedoor-webconsole (開発版)\n".replace("\n", System.lineSeparator()));
        assertThat(show("-V")).startsWith("java-sidedoor-webconsole ");
        assertThat(show("--server.port=0", "-V")).startsWith("java-sidedoor-webconsole ");
    }

    @Test
    void 両方あればヘルプを優先する() {
        assertThat(show("--version", "--help")).isEqualTo(ConsoleApplication.USAGE);
        assertThat(show("-h", "-V")).isEqualTo(ConsoleApplication.USAGE);
    }

    @Test
    void 使い方に書いた既定値は実際の既定値と同じ() {
        new ApplicationContextRunner().withUserConfiguration(Props.class)
                .withInitializer(new ConfigDataApplicationContextInitializer())
                .run(c -> {
                    var env = c.getEnvironment();
                    var usage = ConsoleApplication.USAGE;
                    assertThat(usage).contains("(既定: " + c.getBean(ConsoleProperties.class).backendUrl() + ")");
                    assertThat(usage).contains("(既定: " + env.getProperty("server.address") + ")");
                    assertThat(usage).contains("(既定: " + env.getProperty("server.port") + ")");
                    assertThat(c.getBean(ApiProperties.class).key()).isNull();
                    assertThat(usage).contains("共有キー(既定: なし)");
                });
    }

    @Test
    void 日本語を表せない文字コードのときだけUTF8にする() {
        assertThat(ConsoleApplication.textCharset(StandardCharsets.US_ASCII)).isEqualTo(StandardCharsets.UTF_8);
        assertThat(ConsoleApplication.textCharset(StandardCharsets.UTF_8)).isEqualTo(StandardCharsets.UTF_8);
        Charset windows = Charset.forName("windows-31j");
        assertThat(ConsoleApplication.textCharset(windows)).isEqualTo(windows);
    }
}
