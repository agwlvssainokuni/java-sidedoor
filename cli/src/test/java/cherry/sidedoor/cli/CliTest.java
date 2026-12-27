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
import java.net.InetAddress;
import java.net.ServerSocket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import tools.jackson.databind.JsonNode;

class CliTest {

    record Run(int code, String out, String err) {
        JsonNode json() {
            return Json.MAPPER.readTree(out.getBytes(StandardCharsets.UTF_8));
        }
    }

    @TempDir
    Path tmp;

    Map<String, String> env = new HashMap<>();

    private Run run(String... args) {
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        ByteArrayOutputStream e = new ByteArrayOutputStream();
        int code = SidedoorCli.run(args, env::get, new PrintStream(o, true, StandardCharsets.UTF_8),
                new PrintStream(e, true, StandardCharsets.UTF_8));
        return new Run(code, o.toString(StandardCharsets.UTF_8), e.toString(StandardCharsets.UTF_8));
    }

    private Path script(String rel, String text) throws IOException {
        Path p = tmp.resolve(rel);
        Files.createDirectories(p.getParent());
        Files.writeString(p, text);
        return p;
    }

    private static final String RETURNED = """
            {"outcome":"RETURNED","className":"a.Svc","method":"add(long,long)","type":"java.lang.Long","value":7,"text":"7"}""";

    private static FakeServer.Res ok(String body) {
        return FakeServer.Res.json(200, body);
    }

    @Test
    void invokeはファイルの規約どおりに送りテキストで出す() throws Exception {
        script("a.Svc/add(long,long).js", "// @bean: svc\n[3, 4]");
        try (FakeServer s = new FakeServer(r -> ok(RETURNED))) {
            Run r = run("invoke", tmp.toString(), "--url", s.url() + "/");
            assertThat(r.code()).isZero();
            assertThat(r.out()).contains("OK " + tmp.resolve("a.Svc/add(long,long).js"))
                    .contains("target: a.Svc#add(long,long)").contains("text: 7").contains("total=1 ok=1 ng=0");
            FakeServer.Req req = s.requests.get(0);
            assertThat(req.method()).isEqualTo("POST");
            assertThat(req.uri()).isEqualTo("/sidedoor/v1/invocations");
            assertThat(req.header("Content-type")).isEqualTo("application/json");
            JsonNode body = Json.MAPPER.readTree(req.body());
            assertThat(body.get("className").asString()).isEqualTo("a.Svc");
            assertThat(body.get("method").asString()).isEqualTo("add(long,long)");
            assertThat(body.get("beanName").asString()).isEqualTo("svc");
            assertThat(body.get("script").asString()).isEqualTo("// @bean: svc\n[3, 4]");
        }
    }

    @Test
    void コンテキストパス付きurlとjson出力() throws Exception {
        script("a.Svc/m.js", "");
        try (FakeServer s = new FakeServer(r -> ok(RETURNED))) {
            Run r = run("invoke", tmp.toString(), "--url", s.url() + "/app/", "--format", "json");
            assertThat(s.requests.get(0).uri()).isEqualTo("/app/sidedoor/v1/invocations");
            assertThat(r.code()).isZero();
            JsonNode doc = r.json();
            assertThat(doc.get("total").asInt()).isEqualTo(1);
            JsonNode res = doc.get("results").get(0);
            assertThat(res.get("ok").asBoolean()).isTrue();
            assertThat(res.get("className").asString()).isEqualTo("a.Svc");
            assertThat(res.get("method").asString()).isEqualTo("m");
            assertThat(res.get("response").get("outcome").asString()).isEqualTo("RETURNED");
            assertThat(res.has("error")).isFalse();
        }
    }

    @Test
    void 共通オプションはどの階層の後ろでも効く() throws Exception {
        script("a.Svc/m.js", "1");
        try (FakeServer s = new FakeServer(r -> ok("{\"stubs\":[],\"removed\":0,\"className\":\"a.Svc\",\"method\":\"m\",\"script\":\"1\"}"))) {
            String[][] variants = {
                    { "--url", s.url(), "--format", "json", "stub", "put", tmp.toString() },
                    { "stub", "--url", s.url(), "--format", "json", "put", tmp.toString() },
                    { "stub", "put", "--url", s.url(), "--format", "json", tmp.toString() },
                    { "stub", "put", tmp.toString(), "--url", s.url(), "--format", "json" } };
            for (String[] v : variants) {
                Run r = run(v);
                assertThat(r.code()).as(String.join(" ", v)).isZero();
                assertThat(r.json().get("ok").asInt()).isEqualTo(1);
            }
            assertThat(s.requests).hasSize(4);
            assertThat(run("stub", "list", "--url", s.url(), "--help").out()).contains("Usage");
        }
    }

    @Test
    void 環境変数の共有キーと認証とヘッダを送る() throws Exception {
        script("a.Svc/m.js", "1");
        env.put("SIDEDOOR_API_KEY", "secret");
        env.put("SIDEDOOR_API_HEADER", "X-Key");
        try (FakeServer s = new FakeServer(r -> ok(RETURNED))) {
            Run r = run("invoke", tmp.toString(), "--url", s.url(), "--basic-auth", "u:p", "--header", "X-A: 1",
                    "--header", "X-A: 2", "--header", "Accept: text/x");
            assertThat(r.code()).isZero();
            FakeServer.Req req = s.requests.get(0);
            assertThat(req.header("X-key")).isEqualTo("secret");
            assertThat(req.header("Authorization")).isEqualTo("Basic dTpw");
            assertThat(req.headers().get("X-a")).containsExactly("1", "2");
            assertThat(req.headers().get("Accept")).containsExactly("text/x");
        }
    }

    @Test
    void THREWは失敗で例外の連鎖を出す() throws Exception {
        script("a.Svc/m.js", "1");
        String threw = """
                {"outcome":"THREW","className":"a.Svc","method":"m()","exception":{"type":"java.lang.IllegalStateException",
                "message":"boom","stackTrace":["a.Svc.m(Svc.java:1)","a.B.c(B.java:2)","x1","x2","x3","x4","x5"],
                "cause":{"type":"java.io.IOException","message":"io"}}}""";
        try (FakeServer s = new FakeServer(r -> ok(threw))) {
            Run r = run("invoke", tmp.toString(), "--url", s.url());
            assertThat(r.code()).isEqualTo(1);
            assertThat(r.out()).contains("NG ").contains("target: a.Svc#m()")
                    .contains("exception: java.lang.IllegalStateException: boom").contains("at a.Svc.m(Svc.java:1)")
                    .contains("caused by: java.io.IOException: io").contains("... (2 more)")
                    .contains("total=1 ok=0 ng=1");
        }
    }

    @Test
    void apiのエラーは全件を処理し終了コード1() throws Exception {
        script("a.Svc/m1.js", "1");
        script("a.Svc/m2.js", "1");
        script("a.Svc/m3.js", "1");
        try (FakeServer s = new FakeServer(r -> r.body().contains("\"m2\"")
                ? FakeServer.Res.json(409, "{\"code\":\"METHOD_AMBIGUOUS\",\"message\":\"多い\",\"candidates\":[\"m2(int)\",\"m2(long)\"]}")
                : ok(RETURNED))) {
            Run r = run("invoke", tmp.toString(), "--url", s.url());
            assertThat(r.code()).isEqualTo(1);
            assertThat(s.requests).hasSize(3);
            assertThat(r.out()).contains("METHOD_AMBIGUOUS (HTTP 409): 多い").contains("candidates: m2(int), m2(long)")
                    .contains("total=3 ok=2 ng=1");
        }
    }

    @Test
    void jsonでない応答_リダイレクト_接続エラーは失敗() throws Exception {
        script("a.Svc/m.js", "1");
        try (FakeServer s = new FakeServer(r -> new FakeServer.Res(502, "text/html", "<html>Bad Gateway</html>", Map.of()))) {
            Run r = run("invoke", tmp.toString(), "--url", s.url());
            assertThat(r.code()).isEqualTo(1);
            assertThat(r.out()).contains("HTTP 502").contains("JSON オブジェクトではありません").contains("Bad Gateway");
            Run j = run("invoke", tmp.toString(), "--url", s.url(), "--format", "json");
            JsonNode res = j.json().get("results").get(0);
            assertThat(res.get("ok").asBoolean()).isFalse();
            assertThat(res.get("error").asString()).contains("Bad Gateway");
            assertThat(res.has("response")).isFalse();
        }
        try (FakeServer s = new FakeServer(r -> new FakeServer.Res(302, "text/html", "moved", Map.of("Location", "/login")))) {
            Run r = run("invoke", tmp.toString(), "--url", s.url());
            assertThat(r.code()).isEqualTo(1);
            assertThat(r.out()).contains("リダイレクトは追いません").contains("/login");
            assertThat(s.requests).hasSize(1);
        }
        int port;
        // 127.0.0.1 で空いているポートを得る(全アドレスで得ると、127.0.0.1 では別のプロセスが使っていることがある)。
        try (ServerSocket ss = new ServerSocket(0, 0, InetAddress.getLoopbackAddress())) {
            port = ss.getLocalPort();
        }
        Run r = run("invoke", tmp.toString(), "--url", "http://127.0.0.1:" + port);
        assertThat(r.code()).isEqualTo(1);
        assertThat(r.out()).contains("接続できません").contains("total=1 ok=0 ng=1");
    }

    @Test
    void 読めないファイルはそのファイルだけ失敗し_removeとshowは中身を読まない() throws Exception {
        Files.createDirectories(tmp.resolve("a.Svc"));
        Files.write(tmp.resolve("a.Svc/bad.js"), new byte[] { (byte) 0xff, (byte) 0xff });
        script("a.Svc/good.js", "1");
        try (FakeServer s = new FakeServer(r -> ok(RETURNED))) {
            Run r = run("invoke", tmp.toString(), "--url", s.url());
            assertThat(r.code()).isEqualTo(1);
            assertThat(r.out()).contains("UTF-8 として読み込めません").contains("total=2 ok=1 ng=1");
            assertThat(s.requests).hasSize(1);
        }
        try (FakeServer s = new FakeServer(r -> ok("{\"removed\":1}"))) {
            Run r = run("stub", "remove", tmp.toString(), "--url", s.url());
            assertThat(r.code()).isZero();
            assertThat(s.requests).hasSize(2).allMatch(q -> q.method().equals("DELETE") && q.body().isEmpty());
            assertThat(r.out()).contains("removed: 1");
        }
    }

    @Test
    void クエリは正しくパーセントエンコードされる() throws Exception {
        script("a.b.Svc/toBeStubbed1(Integer,Integer).js", "1");
        script("a.b.Svc/find(String[], 日本).js", "1");
        try (FakeServer s = new FakeServer(r -> ok("{\"removed\":0}"))) {
            run("stub", "remove", tmp.toString(), "--url", s.url());
            assertThat(s.requests).extracting(FakeServer.Req::uri).containsExactly(
                    "/sidedoor/v1/stub?className=a.b.Svc&method=find%28String%5B%5D%2C%20%E6%97%A5%E6%9C%AC%29",
                    "/sidedoor/v1/stub?className=a.b.Svc&method=toBeStubbed1%28Integer%2CInteger%29");
        }
    }

    @Test
    void stubのputとshowは応答のスクリプトを出す_showの未登録は失敗() throws Exception {
        script("a.Svc/m.js", "9999");
        try (FakeServer s = new FakeServer(r -> r.method().equals("PUT")
                ? ok("{\"className\":\"a.Svc\",\"method\":\"m(int)\",\"script\":\"9999\"}")
                : FakeServer.Res.json(404, "{\"code\":\"STUB_NOT_FOUND\",\"message\":\"なし\"}"))) {
            Run put = run("stub", "put", tmp.toString(), "--url", s.url());
            assertThat(put.code()).isZero();
            assertThat(put.out()).contains("target: a.Svc#m(int)").contains("script: 9999");
            assertThat(Json.MAPPER.readTree(s.requests.get(0).body()).get("script").asString()).isEqualTo("9999");
            Run show = run("stub", "show", tmp.toString(), "--url", s.url());
            assertThat(show.code()).isEqualTo(1);
            assertThat(show.out()).contains("STUB_NOT_FOUND");
        }
    }

    @Test
    void 名前のあるファイルではスタブの名前も送り_呼出しでは送らない() throws Exception {
        script("a.Svc/m@注文 A.js", "9999");
        String stub = "{\"className\":\"a.Svc\",\"method\":\"m(int)\",\"name\":\"注文 A\",\"script\":\"9999\"}";
        try (FakeServer s = new FakeServer(r -> r.uri().contains("/stubs") ? ok("{\"stubs\":[" + stub + "]}")
                : r.method().equals("DELETE") ? ok("{\"removed\":1}") : r.uri().contains("/stub") ? ok(stub) : ok(RETURNED))) {
            for (String command : List.of("put", "show", "remove")) {
                Run run = run("stub", command, tmp.toString(), "--url", s.url());
                assertThat(run.out()).contains(command.equals("remove") ? "target: a.Svc#m@注文 A" : "target: a.Svc#m(int)@注文 A");
            }
            assertThat(s.requests).extracting(FakeServer.Req::uri)
                    .containsOnly("/sidedoor/v1/stub?className=a.Svc&method=m&name=%E6%B3%A8%E6%96%87%20A");
            assertThat(run("stub", "put", tmp.toString(), "--url", s.url(), "--format", "json").json().at("/results/0/name")
                    .asString()).isEqualTo("注文 A");
            assertThat(run("stub", "list", "--url", s.url()).out()).contains("a.Svc#m(int)@注文 A");
            assertThat(run("invoke", tmp.toString(), "--url", s.url()).code()).isZero();
            assertThat(Json.MAPPER.readTree(s.requests.getLast().body()).get("method").asString()).isEqualTo("m");
        }
    }

    @Test
    void stubのlistとclear() throws Exception {
        String list = "{\"stubs\":[{\"className\":\"a.Svc\",\"method\":\"m()\",\"script\":\"1\\n2\"}]}";
        try (FakeServer s = new FakeServer(r -> r.method().equals("GET") ? ok(list) : ok("{\"removed\":3}"))) {
            Run l = run("stub", "list", "--class", "a.Svc", "--url", s.url());
            assertThat(l.code()).isZero();
            assertThat(l.out()).contains("a.Svc#m()").contains("total=1");
            assertThat(s.requests.get(0).uri()).isEqualTo("/sidedoor/v1/stubs?className=a.Svc");
            assertThat(run("stub", "list", "--format", "json", "--url", s.url()).json().get("stubs").size()).isEqualTo(1);
            Run c = run("stub", "clear", "--url", s.url());
            assertThat(c.out()).contains("removed=3");
            assertThat(s.requests.get(2).method()).isEqualTo("DELETE");
            assertThat(s.requests.get(2).uri()).isEqualTo("/sidedoor/v1/stubs");
        }
    }

    @Test
    void stubのlistは回数と最後の失敗の理由を見出しの下に出す() throws Exception {
        String list = "{\"stubs\":[{\"className\":\"a.Svc\",\"method\":\"m()\",\"runs\":5,\"replaced\":2,\"failed\":1,\"skipped\":0,"
                + "\"failure\":\"x\\ny\",\"script\":\"1\"},"
                + "{\"className\":\"a.Svc\",\"method\":\"n()\",\"runs\":0,\"replaced\":0,\"failed\":0,\"skipped\":3,\"script\":\"2\"}]}";
        try (FakeServer s = new FakeServer(r -> ok(list))) {
            String out = run("stub", "list", "--url", s.url()).out().replace("\r\n", "\n");
            assertThat(out).contains("a.Svc#m()\n  runs=5 replaced=2 failed=1 skipped=0\n  failure: x\n    y\n  1\n")
                    .contains("a.Svc#n()\n  runs=0 replaced=0 failed=0 skipped=3\n  2\n")
                    .doesNotContain("failure: \n");
        }
    }

    @Test
    void stubのlistは効かない見込みの理由を回数の次に出す() throws Exception {
        String list = "{\"stubs\":[{\"className\":\"a.Svc\",\"method\":\"m()\",\"runs\":0,\"replaced\":0,\"failed\":0,\"skipped\":0,"
                + "\"ineffective\":\"final です\\n別の行\",\"script\":\"1\"},"
                + "{\"className\":\"a.Svc\",\"method\":\"n()\",\"runs\":0,\"replaced\":0,\"failed\":0,\"skipped\":0,\"script\":\"2\"}]}";
        try (FakeServer s = new FakeServer(r -> ok(list))) {
            Run run = run("stub", "list", "--url", s.url());
            assertThat(run.code()).isZero();
            String out = run.out().replace("\r\n", "\n");
            assertThat(out).contains("a.Svc#m()\n  runs=0 replaced=0 failed=0 skipped=0\n  ineffective: final です\n    別の行\n  1\n")
                    .contains("a.Svc#n()\n  runs=0 replaced=0 failed=0 skipped=0\n  2\n");
            assertThat(out.split("ineffective")).hasSize(2);
            assertThat(run("stub", "list", "--url", s.url(), "--format", "json").json().at("/stubs/0/ineffective").asString())
                    .isEqualTo("final です\n別の行");
        }
    }

    @Test
    void stubのputとshowは効かない見込みの理由をスクリプトの前に出し_終了コードは変えない() throws Exception {
        script("a.Svc/m.js", "9999");
        String reason = "final のメソッドには効きません";
        String[] body = { "{\"className\":\"a.Svc\",\"method\":\"m(int)\",\"ineffective\":\"" + reason + "\",\"script\":\"9999\"}" };
        try (FakeServer s = new FakeServer(r -> ok(body[0]))) {
            for (String command : List.of("put", "show")) {
                Run run = run("stub", command, tmp.toString(), "--url", s.url());
                assertThat(run.code()).isZero();
                assertThat(run.out().replace("\r\n", "\n")).contains("target: a.Svc#m(int)\n  ineffective: " + reason + "\n  script: 9999")
                        .endsWith("total=1 ok=1 ng=0 ineffective=1\n");
                assertThat(run("stub", command, tmp.toString(), "--url", s.url(), "--format", "json").json()
                        .at("/results/0/response/ineffective").asString()).isEqualTo(reason);
            }
            body[0] = "{\"className\":\"a.Svc\",\"method\":\"m(int)\",\"script\":\"9999\"}";
            for (String command : List.of("put", "show")) {
                assertThat(run("stub", command, tmp.toString(), "--url", s.url()).out()).doesNotContain("ineffective");
            }
        }
    }

    @Test
    void listとclearの失敗は終了コード1() throws Exception {
        try (FakeServer s = new FakeServer(r -> FakeServer.Res.json(401, "{\"code\":\"UNAUTHORIZED\",\"message\":\"no\"}"))) {
            Run r = run("stub", "list", "--url", s.url());
            assertThat(r.code()).isEqualTo(1);
            assertThat(r.err()).contains("UNAUTHORIZED");
            Run j = run("stub", "clear", "--url", s.url(), "--format", "json");
            assertThat(j.code()).isEqualTo(1);
            assertThat(j.json().get("code").asString()).isEqualTo("UNAUTHORIZED");
        }
        Run r = run("stub", "list", "--url", "http://127.0.0.1:1", "--format", "json");
        assertThat(r.code()).isEqualTo(1);
        assertThat(r.json().get("error").asString()).contains("接続できません");
    }

    @Test
    void 日本語と大きな数値を損なわずjsonに出す() throws Exception {
        script("a.Svc/m.js", "1");
        String body = "{\"outcome\":\"RETURNED\",\"className\":\"a.Svc\",\"method\":\"m()\",\"value\":[12345678901234567890123,0.1234567890123456789012345,1.50],\"text\":\"日本語\"}";
        try (FakeServer s = new FakeServer(r -> ok(body))) {
            Run r = run("invoke", tmp.toString(), "--url", s.url(), "--format", "json");
            assertThat(r.out()).contains("12345678901234567890123").contains("0.1234567890123456789012345")
                    .contains("1.50").contains("日本語");
            assertThat(r.out().strip()).startsWith("{").endsWith("}");
        }
    }

    @Test
    void 引数エラーは終了コード2でapiを呼ばない() throws Exception {
        script("a.Svc/m.js", "1");
        try (FakeServer s = new FakeServer(r -> ok(RETURNED))) {
            String url = s.url();
            assertThat(run("invoke", "--url", url).code()).isEqualTo(2);
            assertThat(run("stub").code()).isEqualTo(2);
            assertThat(run().code()).isEqualTo(2);
            assertThat(run("bogus").code()).isEqualTo(2);
            assertThat(run("invoke", "--bogus", tmp.toString()).code()).isEqualTo(2);
            assertThat(run("invoke", tmp.toString(), tmp.resolve("none").toString(), "--url", url).code()).isEqualTo(2);
            assertThat(run("invoke", tmp.toString(), "--url", "ftp://x").code()).isEqualTo(2);
            assertThat(run("invoke", tmp.toString(), "--url", url, "--header", "nocolon").code()).isEqualTo(2);
            assertThat(run("invoke", tmp.toString(), "--url", url, "--header", "Host: x").code()).isEqualTo(2);
            assertThat(run("invoke", tmp.toString(), "--url", url, "--format", "xml").code()).isEqualTo(2);
            env.put("SIDEDOOR_API_KEY", "   ");
            Run r = run("invoke", tmp.toString(), "--url", url);
            assertThat(r.code()).isEqualTo(2);
            assertThat(r.err()).contains("SIDEDOOR_API_KEY");
            assertThat(s.requests).isEmpty();
        }
    }

    @Test
    void ファイルが0件なら成功() throws Exception {
        Run r = run("invoke", tmp.toString(), "--url", "http://127.0.0.1:1");
        assertThat(r.code()).isZero();
        assertThat(r.out()).contains("total=0 ok=0 ng=0");
    }

    @Test
    void helpとversionは終了コード0() {
        assertThat(run("--help").code()).isZero();
        Run v = run("--version");
        assertThat(v.code()).isZero();
        assertThat(v.out()).startsWith("java-sidedoor-cli");
        assertThat(run("stub", "put", "--version").code()).isZero();
    }

    @Test
    void 想定外の例外は終了コード1で短いメッセージ() throws Exception {
        script("a.Svc/m.js", "1");
        Function<String, String> env2 = k -> null;
        ByteArrayOutputStream e = new ByteArrayOutputStream();
        // 走査できないディレクトリ(読み取り不可)を作る
        Path locked = tmp.resolve("locked");
        Files.createDirectories(locked.resolve("sub"));
        locked.resolve("sub").toFile().setReadable(false);
        try {
            int code = SidedoorCli.run(new String[] { "invoke", locked.toString() }, env2,
                    new PrintStream(new ByteArrayOutputStream()), new PrintStream(e, true, StandardCharsets.UTF_8));
            if (Files.isReadable(locked.resolve("sub"))) {
                return; // root などで読めてしまう環境では検証しない
            }
            assertThat(code).isEqualTo(1);
            assertThat(e.toString(StandardCharsets.UTF_8)).startsWith("エラー:").doesNotContain("\tat ");
        } finally {
            locked.resolve("sub").toFile().setReadable(true);
        }
    }

    @Test
    void シンボリックリンクのDIRと下位ディレクトリをたどる() throws Exception {
        Path real = tmp.resolve("real");
        script("real/a.Svc/m.js", "1");
        Path link = tmp.resolve("link");
        Links.create(link, real);
        Path root = tmp.resolve("root");
        Files.createDirectories(root);
        Links.create(root.resolve("a.Other"), real.resolve("a.Svc"));
        try (FakeServer s = new FakeServer(r -> ok(RETURNED))) {
            assertThat(run("invoke", link.toString(), "--url", s.url()).out()).contains("total=1 ok=1");
            Run r = run("invoke", root.toString(), "--url", s.url());
            assertThat(r.out()).contains("total=1 ok=1");
            assertThat(Json.MAPPER.readTree(s.requests.get(1).body()).get("className").asString()).isEqualTo("a.Other");
        }
    }

    @Test
    void 循環リンクはapiを呼ばず短いメッセージで終了コード1() throws Exception {
        script("d/a.Svc/m.js", "1");
        Links.create(tmp.resolve("d/a.Svc/loop"), tmp.resolve("d"));
        try (FakeServer s = new FakeServer(r -> ok(RETURNED))) {
            Run r = run("invoke", tmp.resolve("d").toString(), "--url", s.url());
            assertThat(r.code()).isEqualTo(1);
            assertThat(r.err()).startsWith("エラー: ").doesNotContain("\tat ");
            assertThat(s.requests).isEmpty();
        }
    }

    @Test
    void headerを複数の階層に書いてもすべて送る_他のオプションは後が優先() throws Exception {
        script("a.Svc/m.js", "1");
        try (FakeServer s = new FakeServer(r -> ok(RETURNED))) {
            Run r = run("--header", "X-A: 1", "--format", "text", "invoke", "--header", "X-B: 2", tmp.toString(),
                    "--header", "X-A: 3", "--url", "http://127.0.0.1:1", "--url", s.url(), "--format", "json");
            assertThat(r.code()).isZero();
            assertThat(r.out().strip()).startsWith("{");
            FakeServer.Req req = s.requests.get(0);
            assertThat(req.headers().get("X-a")).containsExactly("1", "3");
            assertThat(req.header("X-b")).isEqualTo("2");
        }
    }

    @Test
    void 本文が空やjsonでない応答はステータス付きのerrorを出す() throws Exception {
        for (String body : new String[] { "", "null", "[1]" }) {
            try (FakeServer s = new FakeServer(r -> FakeServer.Res.json(200, body))) {
                Run l = run("stub", "list", "--url", s.url(), "--format", "json");
                assertThat(l.code()).as(body).isEqualTo(1);
                assertThat(l.json().get("error").asString()).as(body).contains("HTTP 200");
                script("a.Svc/m.js", "1");
                Run i = run("invoke", tmp.toString(), "--url", s.url(), "--format", "json");
                assertThat(i.json().get("results").get(0).get("error").asString()).as(body).contains("HTTP 200");
            }
        }
    }

    @Test
    void 範囲外のポートは引数エラー() {
        assertThat(run("stub", "list", "--url", "http://127.0.0.1:99999").code()).isEqualTo(2);
    }

    @Test
    void 桁数の多い数値も読める() throws Exception {
        script("a.Svc/m.js", "1");
        String big = "1".repeat(3000);
        try (FakeServer s = new FakeServer(r -> ok("{\"outcome\":\"RETURNED\",\"value\":" + big + ",\"text\":\"x\"}"))) {
            Run r = run("invoke", tmp.toString(), "--url", s.url(), "--format", "json");
            assertThat(r.code()).isZero();
            assertThat(r.out()).contains(big);
        }
    }

    @Test
    void 日本語を表せない文字コードならutf8にする() {
        assertThat(SidedoorCli.textCharset(StandardCharsets.US_ASCII)).isEqualTo(StandardCharsets.UTF_8);
        assertThat(SidedoorCli.textCharset(java.nio.charset.Charset.forName("windows-31j")))
                .isEqualTo(java.nio.charset.Charset.forName("windows-31j"));
        assertThat(SidedoorCli.textCharset(StandardCharsets.UTF_8)).isEqualTo(StandardCharsets.UTF_8);
    }
}
