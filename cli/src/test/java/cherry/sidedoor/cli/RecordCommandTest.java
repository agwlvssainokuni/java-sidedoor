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

    private static final String RECORDING = """
            {"enabled":true,"masked":["password","passwd","pwd","passphrase","secret"]}""";

    private static final String LIST = """
            {"records":[
              {"id":179828753400003,"startedAt":"2026-12-26T21:35:33.751+09:00","request":"POST /api/orders",
               "status":409,"callCount":8,
               "firstCall":{"className":"a.b.OrderService","method":"place(java.lang.String,java.lang.String,java.lang.String,int)",
                            "arguments":["\\"A-1\\"","\\"C001\\"","\\"P002\\"","1"]}},
              {"id":179828753400001,"startedAt":"2026-12-26T21:35:33.654+09:00","request":"POST /api/orders",
               "status":201,"callCount":11,"replaced":true,"rolledBack":true,
               "firstCall":{"className":"a.b.OrderService","method":"place(java.lang.String,java.lang.String,java.lang.String,int)",
                            "arguments":["\\"A-1\\"","\\"C001\\"","\\"P002\\"","1"]}}],
             "suggested":{"base":179828753400001,"target":179828753400003}}""";

    private static final String SHOW = """
            {"id":179828753400003,"startedAt":"2026-12-26T21:35:33.751+09:00","request":"POST /api/orders",
             "status":409,"callCount":2,
             "calls":[
              {"index":0,"depth":0,"className":"a.b.OrderService","method":"place(java.lang.String,int)",
               "arguments":["\\"A-1\\"","1"],"outcome":"THREW",
               "exception":{"type":"a.b.DuplicateException","message":"注文番号が重複しています"},
               "transaction":"a.b.OrderService.place"},
              {"index":1,"depth":1,"className":"a.b.OrderRepository","method":"find(java.lang.String)",
               "arguments":["\\"A-1\\""],"outcome":"RETURNED","result":"Optional[Order{no=\\"A-1\\"}]"}]}""";

    private static final String COMPARISON = """
            {"base":179828753400001,"target":179828753400003,"argumentsDiffer":true,"outsideCalls":true,
             "differences":[
              {"kind":"VALUE",
               "base":{"index":1,"className":"a.b.StockRepository","method":"findByProductCode(java.lang.String)",
                       "arguments":["\\"P002\\""],"outcome":"RETURNED","result":"Optional[Stock{quantity=99}]"},
               "target":{"index":1,"className":"a.b.StockRepository","method":"findByProductCode(java.lang.String)",
                         "arguments":["\\"P002\\""],"outcome":"RETURNED","result":"Optional[Stock{quantity=98}]"},
               "places":[{"path":"quantity","base":"99","target":"98"},{"path":"","base":"x"}],"morePlaces":3},
              {"kind":"EXCEPTION",
               "base":{"index":2,"className":"a.b.PaymentGateway","method":"charge(java.lang.String,java.math.BigDecimal)",
                       "arguments":["\\"A-1\\"","800.00"],"outcome":"RETURNED","result":"PaymentReceipt{paymentNo=\\"PAY-A-1\\"}"},
               "target":{"index":2,"className":"a.b.PaymentGateway","method":"charge(java.lang.String,java.math.BigDecimal)",
                         "arguments":["\\"A-1\\"","800.00"],"outcome":"THREW",
                         "exception":{"type":"a.b.DuplicatePaymentException","message":"決済を受け付け済みです"}}},
              {"kind":"CALL",
               "base":{"index":3,"className":"a.b.A","method":"x()","arguments":[],"outcome":"RETURNED"},"baseOnly":4}],
             "suggested":1,
             "rollbackPoints":[{"className":"a.b.OrderService","method":"place(java.lang.String,int)"}]}""";

    @Test
    void startとstopは本文を付けてPUTし_statusはGETする() throws Exception {
        try (FakeServer s = new FakeServer(r -> ok(RECORDING))) {
            Run start = run("record", "start", "--url", s.url());
            assertThat(start.code()).isZero();
            assertThat(start.out()).isEqualTo("recording=true\nmasked=password,passwd,pwd,passphrase,secret\n");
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
        try (FakeServer s = new FakeServer(r -> ok(LIST))) {
            Run r = run("record", "list", "--url", s.url());
            assertThat(r.code()).isZero();
            assertThat(r.out()).isEqualTo("""
                    #3 409 POST /api/orders startedAt=2026-12-26T21:35:33.751+09:00 calls=8
                      first: a.b.OrderService#place("A-1", "C001", "P002", 1)
                    #1 201 POST /api/orders startedAt=2026-12-26T21:35:33.654+09:00 calls=11
                      first: a.b.OrderService#place("A-1", "C001", "P002", 1)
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
        try (FakeServer s = new FakeServer(r -> ok(SHOW))) {
            Run r = run("record", "show", "3", "--url", s.url());
            assertThat(r.code()).isZero();
            assertThat(r.out()).isEqualTo("""
                    #3 409 POST /api/orders startedAt=2026-12-26T21:35:33.751+09:00 calls=2
                      a.b.OrderService#place(java.lang.String,int)
                        arguments: "A-1", 1
                        threw: a.b.DuplicateException: 注文番号が重複しています
                        transaction: a.b.OrderService.place
                        a.b.OrderRepository#find(java.lang.String)
                          arguments: "A-1"
                          returned: Optional[Order{no="A-1"}]
                    """);
            assertThat(s.requests.get(0).uri()).isEqualTo("/sidedoor/v1/record?id=3");
        }
    }

    @Test
    void showの戻り値なしと記録の印() throws Exception {
        String body = """
                {"id":5,"startedAt":"t","request":"GET /x","status":500,"callCount":1,"truncated":true,
                 "exception":{"type":"java.lang.IllegalStateException","message":"a\\nb"},"replaced":true,
                 "calls":[{"index":0,"depth":0,"className":"a.C","method":"m()","arguments":[],"outcome":"RETURNED",
                           "rolledBack":true}]}""";
        try (FakeServer s = new FakeServer(r -> ok(body))) {
            assertThat(run("record", "show", "5", "--url", s.url()).out()).isEqualTo("""
                    #5 500 GET /x startedAt=t calls=1
                      marks: replaced
                      exception: java.lang.IllegalStateException: a
                        b
                      truncated: 呼出しが多すぎるので、途中から記録していません
                      a.C#m()
                        returned: (戻り値なし)
                        marks: rolledBack
                    """);
        }
    }

    @Test
    void idの書き方() throws Exception {
        try (FakeServer s = new FakeServer(r -> ok(SHOW))) {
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
        try (FakeServer s = new FakeServer(r -> ok("{\"removed\":4}"))) {
            Run r = run("record", "clear", "--url", s.url());
            assertThat(r.out()).isEqualTo("removed=4\n");
            assertThat(s.requests.get(0).method()).isEqualTo("DELETE");
            assertThat(s.requests.get(0).uri()).isEqualTo("/sidedoor/v1/records");
        }
    }

    @Test
    void compareは違いを並べ最後に要点を出す() throws Exception {
        try (FakeServer s = new FakeServer(r -> ok(COMPARISON))) {
            Run r = run("record", "compare", "--url", s.url());
            assertThat(r.code()).isZero();
            assertThat(r.out()).isEqualTo("""
                    base=#1 target=#3
                    [1] VALUE a.b.StockRepository#findByProductCode(java.lang.String)
                      base: ("P002") -> Optional[Stock{quantity=99}]
                      target: ("P002") -> Optional[Stock{quantity=98}]
                      place: quantity: 99 -> 98
                      place: 戻り値: x -> (なし)
                      place: ほか 3 か所
                    [2] EXCEPTION a.b.PaymentGateway#charge(java.lang.String,java.math.BigDecimal)
                      base: ("A-1", 800.00) -> PaymentReceipt{paymentNo="PAY-A-1"}
                      target: ("A-1", 800.00) -> threw a.b.DuplicatePaymentException: 決済を受け付け済みです
                    [3] CALL a.b.A#x()
                      base: a.b.A#x() -> (戻り値なし)
                      target: (なし)
                      calls: base=4 target=0(最初のものだけを示しています)
                    differences=3
                    warning: 引数の値が違うリクエストどうしです
                    warning: 記録した呼出しの外で失敗した可能性があります。rollback のメソッドに、更新を取り消すスタブを試してください
                    rollback: a.b.OrderService#place(java.lang.String,int)
                    candidate: [2] EXCEPTION a.b.PaymentGateway#charge(java.lang.String,java.math.BigDecimal)
                    """);
            assertThat(s.requests.get(0).uri()).isEqualTo("/sidedoor/v1/comparison");
        }
    }

    @Test
    void compareのクエリは指定したものだけ付ける() throws Exception {
        try (FakeServer s = new FakeServer(r -> ok(COMPARISON))) {
            run("record", "compare", "--base", "#1", "--url", s.url());
            run("record", "compare", "--target", "3", "--url", s.url());
            run("record", "compare", "--base", "12", "--target", "179828753400013", "--url", s.url());
            assertThat(s.requests.get(0).uri()).isEqualTo("/sidedoor/v1/comparison?base=1");
            assertThat(s.requests.get(1).uri()).isEqualTo("/sidedoor/v1/comparison?target=3");
            assertThat(s.requests.get(2).uri()).isEqualTo("/sidedoor/v1/comparison?base=12&target=179828753400013");
        }
    }

    @Test
    void 更新を取り消す場所がなければ取消しのスタブを勧めない() throws Exception {
        String body = "{\"base\":100001,\"target\":100002,\"differences\":[],\"outsideCalls\":true,\"rollbackPoints\":[]}";
        try (FakeServer s = new FakeServer(r -> FakeServer.Res.json(200, body))) {
            assertThat(run("record", "compare", "--url", s.url()).out()).isEqualTo(
                    "base=#1 target=#2\ndifferences=0\nwarning: 記録した呼出しの外で失敗した可能性があります\n");
        }
    }

    @Test
    void 比べられなかった呼出しと途中から記録していないことを知らせる() throws Exception {
        String body = """
                {"base":1,"target":2,"differences":[],
                 "uncompared":[{"index":0,"className":"a.b.Items","method":"all()","reason":"PersistentBag"},
                               {"index":3,"className":"a.b.Stocks","method":"find(int)","reason":"大きすぎます"}],
                 "truncated":true,"rollbackPoints":[]}""";
        try (FakeServer s = new FakeServer(r -> ok(body))) {
            assertThat(run("record", "compare", "--url", s.url()).out()).isEqualTo("""
                    base=#1 target=#2
                    differences=0
                    warning: 中身を比べられなかった呼出しがあります: a.b.Items#all(), a.b.Stocks#find(int)
                    warning: 呼出しが多すぎて、途中から記録していません
                    """);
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
        try (FakeServer s = new FakeServer(r -> ok(LIST))) {
            Run r = run("record", "list", "--format", "json", "--url", s.url());
            assertThat(r.code()).isZero();
            assertThat(r.json().get("records").get(0).get("id").asLong()).isEqualTo(179828753400003L);
            assertThat(r.json().get("suggested").get("base").asLong()).isEqualTo(179828753400001L);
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
