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

package cherry.sidedoor.cli;

import java.io.FileDescriptor;
import java.io.FileOutputStream;
import java.io.OutputStreamWriter;
import java.io.PrintStream;
import java.io.PrintWriter;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.function.Function;

import org.jspecify.annotations.Nullable;

import picocli.CommandLine;
import picocli.CommandLine.Command;
import picocli.CommandLine.IVersionProvider;
import picocli.CommandLine.Option;
import picocli.CommandLine.ScopeType;
import tools.jackson.databind.JsonNode;

/** コマンドラインクライアントの入口。終了コードは 0(成功)、1(失敗あり)、2(引数エラー)。 */
@Command(name = "java-sidedoor-cli", versionProvider = SidedoorCli.Version.class,
        description = "java-sidedoor の HTTP API を呼び出すクライアント",
        subcommands = { InvokeCommand.class, StubCommand.class, RecordCommand.class },
        footer = { "", "環境変数: SIDEDOOR_URL(接続先)、SIDEDOOR_API_KEY(共有キー)、SIDEDOOR_API_HEADER(共有キーのヘッダ名)" })
public final class SidedoorCli {

    @Option(names = "--url", paramLabel = "URL", scope = ScopeType.INHERIT,
            description = "接続先(既定: 環境変数 SIDEDOOR_URL、なければ http://localhost:8080)")
    @Nullable String url;

    @Option(names = "--basic-auth", paramLabel = "USER:PASS", scope = ScopeType.INHERIT,
            description = "Basic 認証(Web コンソールやリバースプロキシを経由するとき)")
    @Nullable String basicAuth;

    /** 複数の階層に書かれた --header をすべて残す(階層ごとに値が置き換わらないよう setter で貯める)。 */
    final List<String> headers = new java.util.ArrayList<>();

    @Option(names = "--header", paramLabel = "\"NAME: VALUE\"", scope = ScopeType.INHERIT,
            description = "追加のヘッダ(複数指定可)")
    void addHeader(String header) {
        headers.add(header);
    }

    @Option(names = "--format", paramLabel = "text|json", scope = ScopeType.INHERIT,
            description = "出力形式(既定: text)")
    @Nullable String format;

    @Option(names = { "-h", "--help" }, usageHelp = true, scope = ScopeType.INHERIT, description = "使い方を表示する")
    boolean help;

    @Option(names = { "-V", "--version" }, versionHelp = true, scope = ScopeType.INHERIT, description = "バージョンを表示する")
    boolean version;

    private final Function<String, @Nullable String> env;
    private final PrintStream out;
    private final PrintStream err;

    SidedoorCli(Function<String, @Nullable String> env, PrintStream out, PrintStream err) {
        this.env = env;
        this.out = out;
        this.err = err;
    }

    static final class Version implements IVersionProvider {
        @Override
        public String[] getVersion() {
            String v = SidedoorCli.class.getPackage().getImplementationVersion();
            return new String[] { "java-sidedoor-cli " + (v == null ? "(開発版)" : v) };
        }
    }

    Settings settings() {
        return Settings.resolve(url, basicAuth, headers, format, env);
    }

    PrintStream out() {
        return out;
    }

    PrintStream err() {
        return err;
    }

    /** JSON は文字コードに関わらず UTF-8 で、1文書だけ出す。 */
    void printJson(JsonNode doc) {
        byte[] bytes = Json.MAPPER.writerWithDefaultPrettyPrinter().writeValueAsBytes(doc);
        out.write(bytes, 0, bytes.length);
        out.println();
        out.flush();
    }

    /** 終了コードを返す(テストから呼べるよう、System.exit はしない)。 */
    static int run(String[] args, Function<String, @Nullable String> env, PrintStream out, PrintStream err) {
        SidedoorCli root = new SidedoorCli(env, out, err);
        CommandLine cmd = new CommandLine(root);
        // 階層をまたいで同じオプションを書いたときは、後のものを優先する
        cmd.setOverwrittenOptionsAllowed(true);
        cmd.setOut(new PrintWriter(new OutputStreamWriter(out, out.charset()), true));
        cmd.setErr(new PrintWriter(new OutputStreamWriter(err, err.charset()), true));
        cmd.setParameterExceptionHandler((ex, a) -> {
            err.println(ex.getMessage());
            err.println("使い方: " + ex.getCommandLine().getCommandSpec().qualifiedName() + " --help");
            return 2;
        });
        cmd.setExecutionExceptionHandler((ex, c, r) -> {
            err.println("エラー: " + (ex.getMessage() == null ? ex.getClass().getName() : ex.getMessage()));
            return 1;
        });
        try {
            return cmd.execute(args);
        } finally {
            out.flush();
            err.flush();
        }
    }

    /** 日本語を表せない文字コード(LC_ALL=C など)のときだけ UTF-8 にする。 */
    static Charset textCharset(Charset c) {
        return c.newEncoder().canEncode("日本語") ? c : StandardCharsets.UTF_8;
    }

    public static void main(String[] args) {
        PrintStream out = new PrintStream(new FileOutputStream(FileDescriptor.out), false, textCharset(System.out.charset()));
        PrintStream err = new PrintStream(new FileOutputStream(FileDescriptor.err), false, textCharset(System.err.charset()));
        int code;
        try {
            code = run(args, System::getenv, out, err);
        } catch (Throwable t) {
            err.println("エラー: " + t);
            code = 1;
        }
        out.flush();
        err.flush();
        System.exit(code);
    }
}
