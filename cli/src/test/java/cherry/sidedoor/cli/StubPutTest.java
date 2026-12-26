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

import static org.assertj.core.api.Assertions.assertThat;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;

/** スタブを登録し直しても、ファイルと対象アプリが食い違わず、食い違えば気付けること。 */
class StubPutTest {

    record Run(int code, String out, String err) {

        List<String> lines() {
            return out.lines().toList();
        }

        JsonNode json() {
            return Json.MAPPER.readTree(out);
        }
    }

    @TempDir
    Path tmp;

    /** 対象アプリに登録されているスタブ。キーは {@code クラス#正規の表記@名前} で、名前がなくても {@code @} は付ける。 */
    private final Map<String, String> stubs = new LinkedHashMap<>();

    /** この文字列を含む要求には、エラーを返す。 */
    private String broken = "(なし)";

    private FakeServer server;

    @BeforeEach
    void start() throws IOException {
        server = new FakeServer(this::respond);
    }

    @AfterEach
    void stop() {
        server.close();
    }

    /** 対象アプリと同じく、メソッドの指定を正規の表記にして保持する。 */
    private FakeServer.Res respond(FakeServer.Req req) {
        String path = req.uri().replaceFirst("\\?.*", "");
        Map<String, String> query = !req.uri().contains("?") ? Map.of()
                : Stream.of(req.uri().replaceFirst("[^?]*\\?", "").split("&")).map(pair -> pair.split("=", 2))
                        .collect(Collectors.toMap(pair -> pair[0],
                                pair -> URLDecoder.decode(pair[1], StandardCharsets.UTF_8)));
        if ((req.method() + " " + path + " " + query.values()).contains(broken)) {
            return FakeServer.Res.json(500, "{\"code\":\"INTERNAL_ERROR\",\"message\":\"壊れている\"}");
        }
        if (path.endsWith("/stubs")) {
            ObjectNode body = Json.MAPPER.createObjectNode();
            var array = body.putArray("stubs");
            stubs.forEach((key, script) -> array.add(view(key, script)));
            return FakeServer.Res.json(200, body.toString());
        }
        String method = query.get("method").replaceFirst("\\(String\\)$", "(java.lang.String)");
        String key = query.get("className") + "#" + (method.contains("(") ? method : method + "(java.lang.String)") + "@"
                + query.getOrDefault("name", "");
        return switch (req.method()) {
            case "PUT" -> {
                String script = Json.str(Json.MAPPER.readTree(req.body()), "script");
                stubs.put(key, script);
                yield FakeServer.Res.json(200, view(key, script).toString());
            }
            case "DELETE" -> FakeServer.Res.json(200, "{\"removed\":" + (stubs.remove(key) == null ? 0 : 1) + "}");
            default -> FakeServer.Res.json(200, view(key, stubs.get(key)).toString());
        };
    }

    private static ObjectNode view(String key, String script) {
        String[] parts = key.split("[#@]", 3);
        ObjectNode view = Json.MAPPER.createObjectNode().put("className", parts[0]).put("method", parts[1]);
        if (!parts[2].isEmpty()) {
            view.put("name", parts[2]);
        }
        return view.put("script", script);
    }

    private Run run(String... args) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ByteArrayOutputStream err = new ByteArrayOutputStream();
        String[] all = Stream.concat(Stream.of(args), Stream.of("--url", server.url())).toArray(String[]::new);
        int code = SidedoorCli.run(all, _ -> null, new PrintStream(out, true, StandardCharsets.UTF_8),
                new PrintStream(err, true, StandardCharsets.UTF_8));
        return new Run(code, out.toString(StandardCharsets.UTF_8), err.toString(StandardCharsets.UTF_8));
    }

    private Path script(String rel, String text) throws IOException {
        Path file = tmp.resolve(rel);
        Files.createDirectories(file.getParent());
        return Files.writeString(file, text);
    }

    private List<String> sent() {
        return server.requests.stream().map(req -> req.method() + " " + req.uri().replaceFirst("\\?.*", "")).toList();
    }

    @Test
    void replaceは登録し終えてからファイルにないスタブを外す() throws IOException {
        stubs.put("a.Svc#find(java.lang.String)@", "古い");
        stubs.put("a.Svc#find(java.lang.String)@消した名前", "1");
        stubs.put("a.Svc#find(java.lang.String)@A", "古い");
        stubs.put("b.Other#run()@", "1");
        script("a.Svc/find.js", "新しい");
        script("a.Svc/find(String)@A.js", "新しい");

        Run run = run("stub", "put", tmp.toString(), "--replace");

        assertThat(run.code()).isZero();
        assertThat(run.err()).isEmpty();
        assertThat(run.lines()).endsWith("REMOVED a.Svc#find(java.lang.String)@消した名前", "REMOVED b.Other#run()",
                "total=2 ok=2 ng=0 removed=2");
        assertThat(stubs).containsOnly(Map.entry("a.Svc#find(java.lang.String)@", "新しい"),
                Map.entry("a.Svc#find(java.lang.String)@A", "新しい"));
        assertThat(sent()).as("先に消さない").containsExactly("PUT /sidedoor/v1/stub", "PUT /sidedoor/v1/stub",
                "GET /sidedoor/v1/stubs", "DELETE /sidedoor/v1/stub", "DELETE /sidedoor/v1/stub");

        Run again = run("stub", "put", tmp.toString(), "--replace");
        assertThat(again.code()).isZero();
        assertThat(again.lines()).last().isEqualTo("total=2 ok=2 ng=0 removed=0");
    }

    @Test
    void replaceのjson出力には外したものを加える() throws IOException {
        stubs.put("a.Svc#find(java.lang.String)@消した名前", "1");
        stubs.put("b.Other#run()@", "1");
        script("a.Svc/find.js", "1");
        Run run = run("stub", "put", tmp.toString(), "--replace", "--format", "json");
        assertThat(run.code()).isZero();
        assertThat(run.json().get("total").asInt()).isEqualTo(1);
        assertThat(run.json().get("removed")).hasToString("[{\"className\":\"a.Svc\",\"method\":\"find(java.lang.String)\","
                + "\"name\":\"消した名前\"},{\"className\":\"b.Other\",\"method\":\"run()\"}]");
        assertThat(run.json().has("error")).isFalse();
    }

    @Test
    void replaceを付けなければほかのスタブを調べず外さない() throws IOException {
        stubs.put("b.Other#run()@", "1");
        script("a.Svc/find.js", "1");
        assertThat(run("stub", "put", tmp.toString()).lines()).last().isEqualTo("total=1 ok=1 ng=0");
        assertThat(run("stub", "put", tmp.toString(), "--format", "json").json().has("removed")).isFalse();
        assertThat(stubs).containsKey("b.Other#run()@");
        assertThat(sent()).containsOnly("PUT /sidedoor/v1/stub");
    }

    @Test
    void replaceは1件でも登録に失敗すれば何も外さない() throws IOException {
        stubs.put("b.Other#run()@", "1");
        script("a.Svc/find.js", "1");
        script("a.Svc/bad.js", "1");
        broken = "bad";
        Run run = run("stub", "put", tmp.toString(), "--replace");
        assertThat(run.code()).isEqualTo(1);
        assertThat(run.err().strip()).isEqualTo("エラー: 失敗したファイルがあるので、ほかのスタブを外しませんでした");
        assertThat(run.lines()).last().isEqualTo("total=2 ok=1 ng=1 removed=0");
        assertThat(stubs).containsKey("b.Other#run()@");

        JsonNode json = run("stub", "put", tmp.toString(), "--replace", "--format", "json").json();
        assertThat(json.get("removed")).isEmpty();
        assertThat(json.get("error").asString()).isEqualTo("失敗したファイルがあるので、ほかのスタブを外しませんでした");
        assertThat(sent()).containsOnly("PUT /sidedoor/v1/stub");
    }

    /** ディレクトリの指定の間違いで、全部を消さないため。 */
    @Test
    void replaceはファイルが1件もなければ失敗にする() {
        stubs.put("b.Other#run()@", "1");
        Run run = run("stub", "put", tmp.toString(), "--replace");
        assertThat(run.code()).isEqualTo(1);
        assertThat(run.err().strip()).isEqualTo("エラー: スクリプトファイルが1件もないので、スタブを外しませんでした。ディレクトリの指定を確かめてください");
        assertThat(run.lines()).containsExactly("total=0 ok=0 ng=0 removed=0");
        assertThat(sent()).isEmpty();
    }

    @Test
    void replaceは外せなければ理由を出して残りを続ける() throws IOException {
        stubs.put("b.Other#x()@", "1");
        stubs.put("b.Other#y()@", "1");
        script("a.Svc/find.js", "1");
        broken = "x()";
        Run run = run("stub", "put", tmp.toString(), "--replace");
        assertThat(run.code()).isEqualTo(1);
        assertThat(run.err().strip()).isEqualTo("エラー: b.Other#x() を外せません: INTERNAL_ERROR (HTTP 500): 壊れている");
        assertThat(run.lines()).endsWith("REMOVED b.Other#y()", "total=1 ok=1 ng=0 removed=1");

        broken = "GET";
        run = run("stub", "put", tmp.toString(), "--replace", "--format", "json");
        assertThat(run.code()).isEqualTo(1);
        assertThat(run.json().get("ng").asInt()).isZero();
        assertThat(run.json().get("removed")).isEmpty();
        assertThat(run.json().get("error").asString())
                .isEqualTo("登録済みのスタブを調べられないので、外しませんでした: INTERNAL_ERROR (HTTP 500): 壊れている");
    }

    /** 片方が黙って効かなくなるのを防ぐ。 */
    @Test
    void 同じスタブを指すファイルは後のものを失敗にする() throws IOException {
        Path first = script("x/a.Svc/find.js", "先");
        Path second = script("y/a.Svc/find(String).js", "後");
        script("y/a.Svc/find(String)@別の名前.js", "別");
        String[] dirs = { tmp.resolve("x").toString(), tmp.resolve("y").toString() };

        Run run = run("stub", "put", dirs[0], dirs[1], "--replace");

        String message = first + " と同じスタブを指すので、置き換えました。どちらかを消してください";
        assertThat(run.code()).isEqualTo(1);
        assertThat(run.lines()).containsSubsequence("OK " + first, "NG " + second,
                "  target: a.Svc#find(java.lang.String)", "  error: " + message, "total=3 ok=2 ng=1 removed=0");
        assertThat(stubs).containsEntry("a.Svc#find(java.lang.String)@", "後");

        JsonNode result = run("stub", "put", dirs[0], dirs[1], "--format", "json").json().at("/results/1");
        assertThat(result.get("ok").asBoolean()).isFalse();
        assertThat(result.get("error").asString()).isEqualTo(message);
        assertThat(result.at("/response/script").asString()).isEqualTo("後");

        for (String command : List.of("show", "remove")) {
            assertThat(run("stub", command, dirs[0], dirs[1]).code()).as(command).isZero();
        }
    }

    @Test
    void 重なったディレクトリを指定して同じファイルを2度登録しても失敗にしない() throws IOException {
        script("a.Svc/find.js", "1");
        Files.createDirectories(tmp.resolve("x"));
        Run run = run("stub", "put", tmp.toString(), tmp.resolve("x/../a.Svc").toString());
        assertThat(run.code()).isZero();
        assertThat(run.lines()).last().isEqualTo("total=2 ok=2 ng=0");
    }

    /** 文字化けした名前のファイルを作れない環境でも試せるよう、ファイルは作らない。 */
    @Test
    void 文字化けしたファイル名は送らずに失敗にする() {
        try (Api api = new Api(Settings.resolve(server.url(), null, List.of(), null, _ -> null))) {
            for (FileCommand command : List.of(new StubCommand.Put(), new StubCommand.Remove(), new InvokeCommand())) {
                for (ScriptFile file : List.of(new ScriptFile(Path.of("x.js"), "a.Svc", "find", "��"),
                        new ScriptFile(Path.of("x.js"), "a.Svc", "find(�)", ""),
                        new ScriptFile(Path.of("x.js"), "a.�", "find", ""))) {
                    FileCommand.Result result = command.process(api, file);
                    assertThat(result.ok()).isFalse();
                    assertThat(result.error()).isEqualTo("ファイル名を読めません。文字コードの設定(LC_ALL など)を UTF-8 にしてください");
                    assertThat(result.details()).containsExactly("error: " + result.error());
                }
            }
        }
        assertThat(server.requests).isEmpty();
    }
}
