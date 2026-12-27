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

import java.io.FileDescriptor;
import java.io.FileOutputStream;
import java.io.PrintStream;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;

import org.jspecify.annotations.Nullable;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;

/** Web コンソール。画面の配信と、対象アプリの API への中継を行う。 */
@SpringBootApplication
@ConfigurationPropertiesScan
public class ConsoleApplication {

    /** 使い方。既定値は、application.yml と ConsoleProperties のものと合わせる(ConsoleHelpTest が確かめる)。 */
    static final String USAGE = """
            使い方: java -jar java-sidedoor-webconsole.jar [Spring Boot の引数(--server.port=9090 など)]

            java-sidedoor の Web コンソール。対象アプリの API を中継し、画面を配信する。

            主な設定(環境変数):
              SIDEDOOR_CONSOLE_BACKENDURL  対象アプリの URL(既定: http://localhost:8080)
              SIDEDOOR_API_KEY             対象アプリと同じ共有キー(既定: なし)
              SERVER_ADDRESS               待ち受けるアドレス(既定: 127.0.0.1)
              SERVER_PORT                  待ち受けるポート(既定: 9090)

            すべての設定は、手引き(docs/guide.md の 2.1)を参照:
              https://github.com/agwlvssainokuni/java-sidedoor

            オプション:
              -h, --help     この使い方を表示して終わる
              -V, --version  バージョンを表示して終わる
            """;

    /** jar の Implementation-Version。jar から動いていなければ(版が分からなければ)null。 */
    static @Nullable String version() {
        return ConsoleApplication.class.getPackage().getImplementationVersion();
    }

    /**
     * --help と --version を処理する。どちらかを出したら true(サーバは起動しない)。両方あれば --help を優先する。
     * 日本語の出力は、呼び出し側が用意した out の文字コードで書く。
     */
    static boolean showInfo(String[] args, PrintStream out) {
        if (Arrays.stream(args).anyMatch(a -> a.equals("-h") || a.equals("--help"))) {
            out.print(USAGE);
        } else if (Arrays.stream(args).anyMatch(a -> a.equals("-V") || a.equals("--version"))) {
            String v = version();
            out.println("java-sidedoor-webconsole " + (v == null ? "(開発版)" : v));
        } else {
            return false;
        }
        out.flush();
        return true;
    }

    /** 日本語を表せない文字コード(LC_ALL=C など)のときだけ UTF-8 にする。 */
    static Charset textCharset(Charset c) {
        return c.newEncoder().canEncode("日本語") ? c : StandardCharsets.UTF_8;
    }

    public static void main(String[] args) {
        PrintStream out = new PrintStream(new FileOutputStream(FileDescriptor.out), false, textCharset(System.out.charset()));
        if (showInfo(args, out)) {
            return;
        }
        SpringApplication.run(ConsoleApplication.class, args);
    }
}
