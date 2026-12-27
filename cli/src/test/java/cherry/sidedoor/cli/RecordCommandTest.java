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
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;

import org.junit.jupiter.api.Test;

import tools.jackson.databind.JsonNode;

class RecordCommandTest {

    record Run(int code, String out, String err) {
        JsonNode json() {
            return Json.MAPPER.readTree(out.getBytes(StandardCharsets.UTF_8));
        }
    }

    Map<String, String> env = new HashMap<>();

    /** 出力の全体を比べるので、改行は OS によらず \n にそろえる。 */
    private Run run(String... args) {
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        ByteArrayOutputStream e = new ByteArrayOutputStream();
        int code = SidedoorCli.run(args, env::get, new PrintStream(o, true, StandardCharsets.UTF_8),
                new PrintStream(e, true, StandardCharsets.UTF_8));
        return new Run(code, o.toString(StandardCharsets.UTF_8).replace("\r\n", "\n"),
                e.toString(StandardCharsets.UTF_8).replace("\r\n", "\n"));
    }

    private static FakeServer.Res ok(String body) {
        return FakeServer.Res.json(200, body);
    }

    @Test
    void startとstopは本文を付けてPUTし_statusはGETする() throws Exception {
        try (FakeServer s = FakeServer.serving(200, "recording")) {
            Run start = run("record", "start", "--url", s.url());
            assertThat(start.code()).isZero();
            assertThat(start.out()).isEqualTo("recording=true\nmasked=password,secret\n");
            assertThat(run("record", "stop", "--url", s.url()).code()).isZero();
            Run status = run("record", "status", "--url", s.url());
            assertThat(status.out()).startsWith("recording=true");
            assertThat(s.requests).hasSize(3);
            assertThat(s.requests.get(0).method()).isEqualTo("PUT");
            assertThat(s.requests.get(0).uri()).isEqualTo("/sidedoor/v1/recording");
            assertThat(Json.MAPPER.readTree(s.requests.get(0).body()).get("enabled").asBoolean()).isTrue();
            assertThat(Json.MAPPER.readTree(s.requests.get(1).body()).get("enabled").asBoolean()).isFalse();
            assertThat(s.requests.get(2).method()).isEqualTo("GET");
            assertThat(s.requests.get(2).uri()).isEqualTo("/sidedoor/v1/recording");
        }
    }

    @Test
    void listは新しい順に番号つきで出す() throws Exception {
        try (FakeServer s = FakeServer.serving(200, "records")) {
            Run r = run("record", "list", "--url", s.url());
            assertThat(r.code()).isZero();
            assertThat(r.out()).isEqualTo("""
                    #3 500 POST /api/orders startedAt=2026-12-26T21:35:33.751+09:00 calls=1000
                      first: a.b.OrderService#place("A-1", 1)
                    #1 201 POST /api/orders startedAt=2026-12-26T21:35:33.654+09:00 calls=11
                      first: a.b.OrderService#place("A-1", 1)
                      marks: replaced, rolledBack
                    total=2
                    suggested: base=#1 target=#3
                    """);
            assertThat(s.requests.get(0).method()).isEqualTo("GET");
            assertThat(s.requests.get(0).uri()).isEqualTo("/sidedoor/v1/records");
        }
    }

    @Test
    void 空のlistはtotalだけ() throws Exception {
        try (FakeServer s = new FakeServer(r -> ok("{\"records\":[]}"))) {
            assertThat(run("record", "list", "--url", s.url()).out()).isEqualTo("total=0\n");
        }
    }

    @Test
    void showは呼出しを深さだけ字下げして出す() throws Exception {
        try (FakeServer s = FakeServer.serving(200, "record")) {
            Run r = run("record", "show", "3", "--url", s.url());
            assertThat(r.code()).isZero();
            assertThat(r.out()).isEqualTo("""
                    #3 500 POST /api/orders startedAt=2026-12-26T21:35:33.751+09:00 calls=3
                      marks: replaced, rolledBack
                      exception: a.b.DuplicatePaymentException: 決済を受け付け済みです
                      truncated: 呼出しが多すぎるので、途中から記録していません
                      a.b.AuditService#write()
                        returned: (戻り値なし)
                        marks: rolledBack
                      a.b.OrderService#place(java.lang.String,int)
                        arguments: "A-1", 1
                        threw: a.b.DuplicatePaymentException: 決済を受け付け済みです
                        transaction: a.b.OrderService.place
                        a.b.StockRepository#find(java.lang.String)
                          arguments: "P-2"
                          returned: Stock{quantity=98}
                          marks: replaced
                          transaction: a.b.OrderService.place
                    """);
            assertThat(s.requests.get(0).uri()).isEqualTo("/sidedoor/v1/record?id=3");
        }
    }

    @Test
    void 改行のある例外のメッセージは続きを字下げする() throws Exception {
        String body = FakeServer.sample("record").toString().replace("決済を受け付け済みです", "a\\nb");
        try (FakeServer s = new FakeServer(r -> ok(body))) {
            assertThat(run("record", "show", "3", "--url", s.url()).out()).contains(
                    "\n  exception: a.b.DuplicatePaymentException: a\n    b\n",
                    "\n    threw: a.b.DuplicatePaymentException: a\n      b\n");
        }
    }

    @Test
    void idの書き方() throws Exception {
        try (FakeServer s = FakeServer.serving(200, "record")) {
            assertThat(run("record", "show", "#12", "--url", s.url()).code()).isZero();
            assertThat(run("record", "show", "179828753400012", "--url", s.url()).code()).isZero();
            assertThat(s.requests.get(0).uri()).isEqualTo("/sidedoor/v1/record?id=12");
            assertThat(s.requests.get(1).uri()).isEqualTo("/sidedoor/v1/record?id=179828753400012");
            for (String bad : new String[] { "x", "#", "1a", "-1", "" }) {
                Run r = run("record", "show", bad, "--url", s.url());
                assertThat(r.code()).as(bad).isEqualTo(2);
                assertThat(r.out()).isEmpty();
            }
            assertThat(run("record", "compare", "--base", "x", "--url", s.url()).code()).isEqualTo(2);
            assertThat(run("record", "show", "--url", s.url()).code()).isEqualTo(2);
            assertThat(s.requests).hasSize(2);
        }
    }

    @Test
    void clearはDELETEする() throws Exception {
        try (FakeServer s = FakeServer.serving(200, "removed")) {
            Run r = run("record", "clear", "--url", s.url());
            assertThat(r.out()).isEqualTo("removed=3\n");
            assertThat(s.requests.get(0).method()).isEqualTo("DELETE");
            assertThat(s.requests.get(0).uri()).isEqualTo("/sidedoor/v1/records");
        }
    }

    @Test
    void compareは違いを並べ最後に要点を出す() throws Exception {
        try (FakeServer s = FakeServer.serving(200, "comparison")) {
            Run r = run("record", "compare", "--url", s.url());
            assertThat(r.code()).isZero();
            assertThat(r.out()).isEqualTo("""
                    base=#1 target=#3
                    [1] VALUE a.b.StockRepository#find(java.lang.String)
                      base: ("P-2") -> Stock{quantity=99}
                      target: ("P-2") -> Stock{quantity=98}
                      place: quantity: 99 -> 98
                      place: lines[1]: Line{no=2} -> (なし)
                      place: ほか 7 か所
                    [2] EXCEPTION a.b.PaymentGateway#charge(java.lang.String,java.math.BigDecimal)
                      base: ("A-1", 800.00) -> Receipt{no="PAY-1"}
                      target: ("A-1", 800.00) -> threw a.b.DuplicatePaymentException: 決済を受け付け済みです
                    [3] CALL a.b.Coupons#use(int)
                      base: a.b.Coupons#use(1) -> threw a.b.DuplicatePaymentException: 決済を受け付け済みです
                      target: (なし)
                    [4] CALL a.b.ErrorService#report()
                      base: a.b.AuditService#write() -> (戻り値なし)
                      target: a.b.ErrorService#report() -> (戻り値なし)
                      calls: base=4 target=2(最初のものだけを示しています)
                    differences=4
                    warning: 引数の値が違うリクエストどうしです
                    warning: 中身を比べられなかった呼出しがあります: a.b.Files#open()
                    warning: 呼出しが多すぎて、途中から記録していません
                    rollback: a.b.OrderService#place(java.lang.String,int)
                    rollback: a.b.AuditService#write()
                    candidate: [2] EXCEPTION a.b.PaymentGateway#charge(java.lang.String,java.math.BigDecimal)
                    """);
            assertThat(s.requests.get(0).uri()).isEqualTo("/sidedoor/v1/comparison");
        }
    }

    @Test
    void compareのクエリは指定したものだけ付ける() throws Exception {
        try (FakeServer s = FakeServer.serving(200, "comparison")) {
            run("record", "compare", "--base", "#1", "--url", s.url());
            run("record", "compare", "--target", "3", "--url", s.url());
            run("record", "compare", "--base", "12", "--target", "179828753400013", "--url", s.url());
            assertThat(s.requests.get(0).uri()).isEqualTo("/sidedoor/v1/comparison?base=1");
            assertThat(s.requests.get(1).uri()).isEqualTo("/sidedoor/v1/comparison?target=3");
            assertThat(s.requests.get(2).uri()).isEqualTo("/sidedoor/v1/comparison?base=12&target=179828753400013");
        }
    }

    @Test
    void 記録の外で失敗した可能性を知らせ更新を取り消す場所があれば取消しのスタブを勧める() throws Exception {
        try (FakeServer s = FakeServer.serving(200, "comparison-outside")) {
            assertThat(run("record", "compare", "--url", s.url()).out()).isEqualTo("""
                    base=#1 target=#3
                    differences=0
                    warning: 記録した呼出しの外で失敗した可能性があります。rollback のメソッドに、更新を取り消すスタブを試してください
                    rollback: a.b.OrderService#place(java.lang.String,int)
                    """);
        }
        String body = "{\"base\":100001,\"target\":100002,\"differences\":[],\"outsideCalls\":true,\"rollbackPoints\":[]}";
        try (FakeServer s = new FakeServer(r -> FakeServer.Res.json(200, body))) {
            assertThat(run("record", "compare", "--url", s.url()).out()).isEqualTo(
                    "base=#1 target=#2\ndifferences=0\nwarning: 記録した呼出しの外で失敗した可能性があります\n");
        }
    }

    @Test
    void 戻り値そのものが違う場所は戻り値と示す() throws Exception {
        String body = FakeServer.sample("comparison").toString().replace("\"path\":\"quantity\"", "\"path\":\"\"");
        try (FakeServer s = new FakeServer(r -> ok(body))) {
            assertThat(run("record", "compare", "--url", s.url()).out()).contains("  place: 戻り値: 99 -> 98\n");
        }
    }

    @Test
    void 違いがなければ要点だけ() throws Exception {
        String body = "{\"base\":1,\"target\":2,\"differences\":[],\"rollbackPoints\":[]}";
        try (FakeServer s = new FakeServer(r -> ok(body))) {
            assertThat(run("record", "compare", "--url", s.url()).out()).isEqualTo("base=#1 target=#2\ndifferences=0\n");
        }
    }

    @Test
    void json出力は応答の本文をそのまま出す() throws Exception {
        try (FakeServer s = FakeServer.serving(200, "records")) {
            Run r = run("record", "list", "--format", "json", "--url", s.url());
            assertThat(r.code()).isZero();
            assertThat(r.json()).isEqualTo(FakeServer.sample("records"));
        }
    }

    @Test
    void apiのエラーは終了コード1で理由を標準エラーに出す() throws Exception {
        String err = "{\"code\":\"RECORD_NOT_FOUND\",\"message\":\"記録がありません\"}";
        try (FakeServer s = new FakeServer(r -> FakeServer.Res.json(404, err))) {
            Run r = run("record", "show", "9", "--url", s.url());
            assertThat(r.code()).isEqualTo(1);
            assertThat(r.out()).isEmpty();
            assertThat(r.err()).contains("RECORD_NOT_FOUND").contains("HTTP 404").contains("記録がありません");
            Run j = run("record", "compare", "--format", "json", "--url", s.url());
            assertThat(j.code()).isEqualTo(1);
            assertThat(j.json().get("code").asString()).isEqualTo("RECORD_NOT_FOUND");
        }
    }

    @Test
    void 接続エラーは終了コード1() {
        Run t = run("record", "status", "--url", "http://127.0.0.1:1");
        assertThat(t.code()).isEqualTo(1);
        assertThat(t.out()).isEmpty();
        assertThat(t.err()).contains("接続できません");
        Run j = run("record", "clear", "--url", "http://127.0.0.1:1", "--format", "json");
        assertThat(j.code()).isEqualTo(1);
        assertThat(j.json().get("error").asString()).contains("接続できません");
    }
}
