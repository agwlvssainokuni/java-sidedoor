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
import static org.assertj.core.api.Assertions.tuple;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import tools.jackson.databind.JsonNode;

/** 比べた結果から、スタブのファイルを作る。 */
class RecordStubCommandTest {

    private static final String CHARGE = "charge(java.lang.String,java.math.BigDecimal)";

    private static final String COMPARISON = """
            {"base":179828753400001,"target":179828753400003,
             "differences":[
              {"kind":"VALUE","base":{"index":4,"className":"a.b.Stock","method":"find(int)","arguments":["1"]},
               "target":{"index":5,"className":"a.b.Stock","method":"find(int)","arguments":["1"]}},
              {"kind":"EXCEPTION","base":{"index":6,"className":"a.b.Gateway","method":"%1$s","arguments":[]},
               "target":{"index":7,"className":"a.b.Gateway","method":"%1$s","arguments":[]}},
              {"kind":"CALL","base":{"index":8,"className":"a.b.Repo","method":"insert()","arguments":[]}}],
             "suggested":1,
             "rollbackPoints":[{"className":"a.b.Orders","method":"place(int)","script":"tx.setRollbackOnly()",
                                "warnings":["確定をきっかけに動く処理は動きません","決済やメールは取り消せません"]},
                               {"className":"a.b.Audit","method":"write()","script":"x","warnings":[]}]}""".formatted(CHARGE);

    private static final String SCRIPT = """
            {"className":"a.b.Gateway","method":"%s","forms":[
              {"form":"CONDITIONAL","name":"A-1,800.00","script":"// 注意: x\\n条件つき","notes":["x は含めていません"],"warnings":["条件を絞っています"]},
              {"form":"UNCONDITIONAL","script":"いつも","notes":[],"warnings":["いつも返します"]}]}""".formatted(CHARGE);

    /** 勧めるものが2つ、勧めないものが1つ、作れないものが1つ。 */
    private static final String REPLAY = """
            {"stubs":[
              {"call":4,"className":"a.b.Stock","method":"find(int)","difference":"VALUE","recommended":false,"name":"1",
               "form":"CONDITIONAL","script":"見ただけ","notes":[],"warnings":[]},
              {"call":6,"className":"a.b.Gateway","method":"%s","difference":"EXCEPTION","recommended":true,"name":"A-1,800.00",
               "form":"CONDITIONAL","script":"// 注意: x\\n条件つき","notes":["x は含めていません"],"warnings":["ほかにも効きます"]},
              {"call":8,"className":"a.b.Orders","method":"place(int)","difference":"CALL","recommended":true,
               "form":"UNCONDITIONAL","script":"1","notes":[],"warnings":[]}],
             "unavailable":[{"call":9,"className":"a.b.Files","method":"open()","reason":"ストリームです"}]}""".formatted(CHARGE);

    private static final String METHODS = """
            {"methods":[{"method":"%s","shortMethod":"charge(String,BigDecimal)"},
                        {"method":"place(int)","shortMethod":"place(int)"},
                        {"method":"find(int)","shortMethod":"find(int)"}]}""".formatted(CHARGE);

    record Run(int code, String out, String err) {
    }

    @TempDir
    Path tmp;

    /** パスごとの応答。 */
    private final Map<String, FakeServer.Res> responses = new HashMap<>();

    /** 送られた要求の、パスとクエリ。 */
    private List<String> requests = List.of();

    @BeforeEach
    void setUp() {
        respond("/comparison", COMPARISON);
        respond("/record-script", SCRIPT);
        respond("/replay", REPLAY);
        respond("/methods", METHODS);
    }

    private void respond(String path, String body) {
        responses.put(path, FakeServer.Res.json(200, body));
    }

    private Run run(String... args) throws Exception {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ByteArrayOutputStream err = new ByteArrayOutputStream();
        try (FakeServer server = new FakeServer(
                request -> responses.get(request.uri().replaceFirst("^/sidedoor/v1", "").replaceFirst("\\?.*", "")))) {
            String[] all = Stream.concat(Stream.of("record", "stub", "--url", server.url()), Stream.of(args))
                    .toArray(String[]::new);
            int code = SidedoorCli.run(all, _ -> null, new PrintStream(out, true, StandardCharsets.UTF_8),
                    new PrintStream(err, true, StandardCharsets.UTF_8));
            requests = server.requests.stream().map(request -> request.uri().replaceFirst("^/sidedoor/v1", "")).toList();
            return new Run(code, out.toString(StandardCharsets.UTF_8).replace("\r\n", "\n"),
                    err.toString(StandardCharsets.UTF_8).replace("\r\n", "\n"));
        }
    }

    private List<Path> files() throws IOException {
        try (Stream<Path> walk = Files.walk(tmp)) {
            return walk.filter(Files::isRegularFile).toList();
        }
    }

    @Test
    void 勧められたものをまとめて作りstub_putで使える名前で保存する() throws Exception {
        Path dir = tmp.resolve("new/stubs");
        Run run = run(dir.toString());
        assertThat(run.code()).as(run.err()).isZero();
        assertThat(requests).hasSize(4).startsWith("/comparison").endsWith("/methods?className=a.b.Gateway",
                "/methods?className=a.b.Orders");
        assertThat(requests.get(1).split("[?&]")).containsExactlyInAnyOrder("/replay", "base=179828753400001",
                "target=179828753400003");
        Path charge = dir.resolve("a.b.Gateway").resolve("charge(String,BigDecimal)@A-1,800.00.js");
        Path place = dir.resolve("a.b.Orders").resolve("place(int).js");
        assertThat(files()).containsExactlyInAnyOrder(charge, place);
        assertThat(charge).content().isEqualTo("// 注意: x\n条件つき\n");
        assertThat(run.out()).isEqualTo("""
                compared: base=#1 target=#3
                OK %s
                  target: a.b.Gateway#%s@A-1,800.00
                  form: CONDITIONAL
                  warning: x は含めていません
                  warning: ほかにも効きます
                OK %s
                  target: a.b.Orders#place(int)
                  form: UNCONDITIONAL
                warning: スタブを作れません: a.b.Files#open(): ストリームです
                total=2
                """.formatted(charge, CHARGE, place));
        assertThat(ScriptFile.collect(List.of(dir))).extracting(ScriptFile::className, ScriptFile::method, ScriptFile::name)
                .containsExactlyInAnyOrder(tuple("a.b.Gateway", "charge(String,BigDecimal)", "A-1,800.00"),
                        tuple("a.b.Orders", "place(int)", ""));
    }

    @Test
    void 比べる記録を指定できる() throws Exception {
        assertThat(run(tmp.toString(), "--base", "1", "--target", "#3").code()).isZero();
        assertThat(requests.getFirst()).isEqualTo("/comparison?base=1&target=3");
        assertThat(run(tmp.toString(), "--base", "x").code()).isEqualTo(2);
        assertThat(requests).isEmpty();
    }

    /** 別のリクエストの分は、名前が違うので、先に作ったファイルを置き換えない。 */
    @Test
    void 勧める名前が違えば別のファイルになる() throws Exception {
        assertThat(run(tmp.toString()).code()).isZero();
        respond("/replay", REPLAY.replace("A-1,800.00", "B-2,800.00"));
        assertThat(run(tmp.toString()).code()).isZero();
        assertThat(files()).extracting(file -> file.getFileName().toString()).containsExactlyInAnyOrder(
                "charge(String,BigDecimal)@A-1,800.00.js", "charge(String,BigDecimal)@B-2,800.00.js", "place(int).js");
    }

    @Test
    void alwaysならいつも返す形にする() throws Exception {
        Run run = run(tmp.toString(), "--difference", "2", "--always");
        assertThat(files()).containsExactly(tmp.resolve("a.b.Gateway").resolve("charge(String,BigDecimal).js"));
        assertThat(files().getFirst()).hasContent("いつも\n");
        assertThat(run.out()).contains("form: UNCONDITIONAL\n", "warning: いつも返します")
                .doesNotContain("x は含めていません", "条件を絞っています");
        // いつも返す形だけなら、alwaysでなくても、その形になる。
        respond("/record-script", "{\"className\":\"a.b.Gateway\",\"method\":\"" + CHARGE
                + "\",\"forms\":[{\"form\":\"UNCONDITIONAL\",\"script\":\"1\",\"notes\":[],\"warnings\":[]}]}");
        for (String[] args : List.of(new String[] { tmp.toString(), "--force", "--difference", "2" },
                new String[] { tmp.toString(), "--force", "--difference", "2", "--always" })) {
            assertThat(run(args).out()).contains("form: UNCONDITIONAL\n");
        }
    }

    @Test
    void 番号で選んだ違いの分だけを作れる() throws Exception {
        run(tmp.toString(), "--difference", "1");
        assertThat(requests.get(1).split("[?&]")).containsExactlyInAnyOrder("/record-script", "id=179828753400001",
                "call=4", "target=179828753400003", "targetCall=5");
        assertThat(files()).containsExactly(tmp.resolve("a.b.Gateway").resolve("charge(String,BigDecimal)@A-1,800.00.js"));
        assertThat(files().getFirst()).content().contains("条件つき");
        for (String number : List.of("0", "4")) {
            Run run = run(tmp.toString(), "--difference", number);
            assertThat(run.code()).isEqualTo(1);
            assertThat(run.err()).isEqualTo("エラー: 違い [" + number + "] はありません。違いは 3 件です\n");
        }
        Run call = run(tmp.toString(), "--difference", "3");
        assertThat(call.code()).isEqualTo(1);
        assertThat(call.err()).contains("片方だけの呼出しなので");
        assertThat(requests).hasSize(1);
    }

    @Test
    void rollbackなら最初の場所に更新だけを取り消すスクリプトを作る() throws Exception {
        Run run = run(tmp.toString(), "--rollback");
        assertThat(requests).containsExactly("/comparison", "/methods?className=a.b.Orders");
        assertThat(files()).containsExactly(tmp.resolve("a.b.Orders").resolve("place(int).js"));
        assertThat(files().getFirst()).hasContent("tx.setRollbackOnly()\n");
        assertThat(run.out()).contains("target: a.b.Orders#place(int)\n", "form: ROLLBACK\n",
                "warning: 確定をきっかけに動く処理は動きません\n", "warning: 決済やメールは取り消せません\n");
        respond("/comparison", "{\"base\":1,\"target\":2,\"differences\":[],\"rollbackPoints\":[]}");
        assertThat(run(tmp.toString(), "--rollback").err()).contains("更新を取り消す場所がありません");
    }

    @Test
    void 勧められるものがなければ理由を示し取消しのスタブを勧める() throws Exception {
        String none = "{\"base\":1,\"target\":2,\"differences\":[],\"outsideCalls\":true,\"rollbackPoints\":[%s]}";
        String point = "{\"className\":\"a.B\",\"method\":\"m()\",\"script\":\"x\"}";
        respond("/replay", REPLAY.replace("\"recommended\":true", "\"recommended\":false").replaceFirst("\"unavailable\":(?s:.*)", "\"unavailable\":[]}"));
        respond("/comparison", none.formatted(point));
        Run run = run(tmp.toString());
        assertThat(run.code()).isEqualTo(1);
        assertThat(run.err()).contains("結果の違いがない", "--rollback");
        respond("/comparison", none.formatted(""));
        assertThat(run(tmp.toString()).err()).contains("結果の違いがない").doesNotContain("--rollback");
        String uncompared = none.formatted("").replace("\"outsideCalls\":true",
                "\"uncompared\":[{\"index\":1,\"className\":\"a.B\",\"method\":\"all()\",\"reason\":\"x\"}]");
        respond("/comparison", uncompared);
        assertThat(run(tmp.toString()).err()).contains("結果の違いがない", "。中身を比べられなかった呼出しがあります: a.B#all()");
        respond("/replay", REPLAY.replace("\"recommended\":true", "\"recommended\":false"));
        assertThat(run(tmp.toString()).err()).isEqualTo("エラー: スタブを作れません: a.b.Files#open(): ストリームです\n");
        assertThat(files()).isEmpty();

        respond("/replay", REPLAY);
        assertThat(run(tmp.toString()).out()).contains("\nwarning: 中身を比べられなかった呼出しがあります: a.B#all()\n");
        respond("/comparison", none.formatted(point));
        assertThat(run(tmp.toString()).out()).contains("\nwarning: 記録した呼出しの外で失敗した可能性があります。--rollback で");
    }

    /** 人が直したものを消さない。 */
    @Test
    void 内容の違うファイルがあれば1つも書かずforceを付けたときだけ置き換える() throws Exception {
        run(tmp.toString());
        Path charge = tmp.resolve("a.b.Gateway").resolve("charge(String,BigDecimal)@A-1,800.00.js");
        Path place = tmp.resolve("a.b.Orders").resolve("place(int).js");
        assertThat(run(tmp.toString()).code()).as("同じ内容なら、作り直しても変わらない").isZero();
        Files.writeString(place, "直した");
        Files.delete(charge);
        Run run = run(tmp.toString());
        assertThat(run.code()).isEqualTo(1);
        assertThat(run.err()).isEqualTo("エラー: 内容の違うファイルがすでにあります。置き換えるなら --force を付けてください: " + place + "\n");
        assertThat(place).hasContent("直した");
        assertThat(charge).doesNotExist();
        assertThat(run(tmp.toString(), "--force").code()).isZero();
        assertThat(place).hasContent("1");
        assertThat(charge).exists();
    }

    @Test
    void 書けない場所なら理由を示す() throws Exception {
        Path file = Files.writeString(tmp.resolve("file"), "x");
        Run run = run(file.toString());
        assertThat(run.code()).isEqualTo(1);
        assertThat(run.err()).startsWith("エラー: ファイルを書けません: ");
    }

    @Test
    void json出力は成功でも失敗でも1つの文書にする() throws Exception {
        JsonNode made = Json.MAPPER.readTree(run(tmp.toString(), "--format", "json").out());
        assertThat(made.propertyNames()).containsExactly("base", "target", "stubs", "unavailable", "warnings");
        assertThat(made.path("base").asLong()).isEqualTo(179828753400001L);
        assertThat(made.path("stubs")).hasSize(2);
        JsonNode charge = made.at("/stubs/0");
        assertThat(charge.propertyNames()).containsExactly("file", "className", "method", "name", "form", "warnings");
        assertThat(charge.path("file").asString()).isEqualTo(
                tmp.resolve("a.b.Gateway").resolve("charge(String,BigDecimal)@A-1,800.00.js").toString());
        assertThat(charge.path("warnings").toString()).isEqualTo("[\"x は含めていません\",\"ほかにも効きます\"]");
        assertThat(made.at("/stubs/1").has("name")).isFalse();
        assertThat(made.at("/unavailable/0/reason").asString()).isEqualTo("ストリームです");

        Files.writeString(Path.of(charge.path("file").asString()), "直した");
        Run exists = run(tmp.toString(), "--format", "json");
        assertThat(exists.code()).isEqualTo(1);
        assertThat(Json.MAPPER.readTree(exists.out()).path("error").asString()).startsWith("内容の違うファイルがすでにあります");
    }

    @Test
    void 応答が失敗ならファイルを作らず理由を示す() throws Exception {
        for (String path : List.of("/comparison", "/replay", "/methods")) {
            setUp();
            responses.put(path, FakeServer.Res.json(422, "{\"code\":\"SCRIPT_UNAVAILABLE\",\"message\":\"作れません\"}"));
            Run run = run(tmp.toString(), "--format", "json");
            assertThat(run.code()).as(path).isEqualTo(1);
            assertThat(run.err()).isEqualTo("エラー: SCRIPT_UNAVAILABLE (HTTP 422): 作れません\n");
            assertThat(Json.MAPPER.readTree(run.out()).path("code").asString()).isEqualTo("SCRIPT_UNAVAILABLE");
            assertThat(files()).isEmpty();
        }
    }

    @Test
    void 引数の誤りは終了コード2で要求を送らない() throws Exception {
        for (String[] args : List.of(new String[0], new String[] { "d", "--difference", "1", "--rollback" },
                new String[] { "d", "--rollback", "--always" }, new String[] { "d", "--always" }, new String[] { "d", "--difference", "x" })) {
            assertThat(run(args).code()).as(String.join(" ", args)).isEqualTo(2);
            assertThat(requests).isEmpty();
        }
    }
}
