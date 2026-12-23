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

package cherry.sidedoor.integration;

import java.io.File;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import org.awaitility.Awaitility;
import org.awaitility.core.ConditionTimeoutException;
import org.awaitility.core.TerminalFailureException;

/** 実プロセスで動かした対象アプリ。 */
final class AppProcess implements AutoCloseable {

    /** CI の遅い環境でも足りる長さにする。 */
    private static final Duration TIMEOUT = Duration.ofMinutes(2);

    private static final Pattern PORT = Pattern.compile("Tomcat started on port (\\d+)");

    private static final Pattern STARTED = Pattern.compile("Started \\w+ in [\\d.]+ seconds");

    private final Process process;

    private final Path log;

    private AppProcess(Process process, Path log) {
        this.process = process;
        this.log = log;
    }

    /**
     * 起動し、要求を受け付けられるようになるまで待つ。
     *
     * @param directory 引数ファイルとログを置くディレクトリ
     * @param mainClass 対象アプリの main を持つクラスの名前
     */
    static AppProcess start(Path directory, List<Path> classpath, String mainClass, String... arguments)
            throws IOException {
        Path argumentFile = directory.resolve("java.args");
        Path log = directory.resolve("app.log");
        // クラスパスはコマンドラインの長さの上限(Windows では 32767 文字)を超えうるので、引数ファイルで渡す。
        List<String> lines = new ArrayList<>(List.of("--enable-native-access=ALL-UNNAMED",
                "--sun-misc-unsafe-memory-access=allow", "-Dstdout.encoding=UTF-8", "-Dstderr.encoding=UTF-8",
                // 使われなくなったものがすぐ回収されるようにする(残っているものを数えるテストのため)。
                "-XX:SoftRefLRUPolicyMSPerMB=0", "-D" + ProcessMain.MAIN_CLASS + "=" + mainClass, "-cp",
                quote(classpath.stream().map(Path::toString).collect(Collectors.joining(File.pathSeparator))),
                // テストの JVM のシステムプロパティ(ルートの build.gradle.kts の server.address)は届かないので、ここで渡す。
                ProcessMain.class.getName(), "--server.port=0", "--server.address=127.0.0.1"));
        for (String argument : arguments) {
            lines.add(quote(argument));
        }
        Files.write(argumentFile, lines, Charset.forName(System.getProperty("native.encoding")));

        String java = Path.of(System.getProperty("java.home"), "bin", "java").toString();
        Process process = new ProcessBuilder(java, "@" + argumentFile).redirectErrorStream(true)
                .redirectOutput(log.toFile()).start();
        AppProcess app = new AppProcess(process, log);
        try {
            app.awaitStarts(1);
        } catch (Throwable e) {
            app.close();
            throw e;
        }
        return app;
    }

    /** 引数ファイルの引用符の中では、逆斜線がエスケープになる。 */
    private static String quote(String value) {
        return '"' + value.replace("\\", "\\\\").replace("\"", "\\\"") + '"';
    }

    /** 起動した回数。DevTools の再起動でも増える。 */
    int starts() {
        return (int) STARTED.matcher(log()).results().count();
    }

    void awaitStarts(int count) {
        try {
            Awaitility.await().atMost(TIMEOUT).pollInterval(Duration.ofMillis(50))
                    .failFast("プロセスが終了しました", () -> !process.isAlive())
                    .until(() -> starts() >= count);
        } catch (ConditionTimeoutException | TerminalFailureException e) {
            throw new AssertionError("対象アプリが起動しません(" + count + " 回目)。ログ:\n" + log(), e);
        }
    }

    /** 今のポート。空いているものを OS に選ばせるので、再起動のたびに変わる。 */
    int port() {
        Matcher matcher = PORT.matcher(log());
        return matcher.results().reduce((first, second) -> second).map(result -> Integer.parseInt(result.group(1)))
                .orElseThrow(() -> new AssertionError("ポートが分かりません。ログ:\n" + log()));
    }

    String log() {
        try {
            return new String(Files.readAllBytes(log), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** 標準入力を閉じて正常に終わらせ、終わらなければ強制的に止める。戻ったときには必ず終わっている。 */
    @Override
    public void close() throws IOException {
        try {
            process.getOutputStream().close();
            if (!process.waitFor(20, TimeUnit.SECONDS)) {
                process.destroyForcibly().waitFor();
            }
        } catch (InterruptedException e) {
            process.destroyForcibly();
            Thread.currentThread().interrupt();
        }
    }
}
