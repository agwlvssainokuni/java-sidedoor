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

package cherry.sidedoor.web;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.stream.Stream;

import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import cherry.sidedoor.ErrorCode;
import cherry.sidedoor.generate.ProposedStub;
import cherry.sidedoor.generate.ProposedStub.Form;
import cherry.sidedoor.generate.ReplayPlan;
import cherry.sidedoor.record.RecordComparison.Kind;
import cherry.sidedoor.resolve.BeanCandidate;
import cherry.sidedoor.web.InvocationView.Outcome;
import cherry.sidedoor.web.RecordViews.CallView;
import cherry.sidedoor.web.RecordViews.ComparisonView;
import cherry.sidedoor.web.RecordViews.DifferenceView;
import cherry.sidedoor.web.RecordViews.FirstCallView;
import cherry.sidedoor.web.RecordViews.PairView;
import cherry.sidedoor.web.RecordViews.PlaceView;
import cherry.sidedoor.web.RecordViews.RecordView;
import cherry.sidedoor.web.RecordViews.RecordingView;
import cherry.sidedoor.web.RecordViews.RecordsView;
import cherry.sidedoor.web.RecordViews.RollbackPointView;
import cherry.sidedoor.web.RecordViews.ThrownView;
import cherry.sidedoor.web.RecordViews.UncomparedView;
import cherry.sidedoor.web.SidedoorServlet.BeansView;
import cherry.sidedoor.web.SidedoorServlet.MethodView;
import cherry.sidedoor.web.SidedoorServlet.MethodsView;
import cherry.sidedoor.web.SidedoorServlet.RemovedView;
import cherry.sidedoor.web.SidedoorServlet.StubView;
import cherry.sidedoor.web.SidedoorServlet.StubsView;
import tools.jackson.databind.json.JsonMapper;

/**
 * 応答の見本({@code src/test/resources/api})が、本物の応答と同じ形であること。項目の並びも比べる。
 *
 * <p>同じ見本を、画面は型検査で、CLI はテストで読む。応答の形を変えると、まずここが落ちる。見本を直すと、合わせていない画面と CLI が
 * 落ちる。そのため、省ける項目もすべて入れる。一緒には付かない項目は、配列の要素か、ファイルを分ける。
 */
class ApiSampleTest {

    private static final Path DIRECTORY = Path.of("src/test/resources/api");

    private static final long BASE = 179828753400001L;

    private static final long TARGET = 179828753400003L;

    private static final String ORDERS = "a.b.OrderService";

    private static final String PLACE = "place(java.lang.String,int)";

    private static final String STOCKS = "a.b.StockRepository";

    private static final String FIND = "find(java.lang.String)";

    private static final List<String> SEARCHED = List.of("\"P-2\"");

    private static final String GATEWAY = "a.b.PaymentGateway";

    private static final String CHARGE = "charge(java.lang.String,java.math.BigDecimal)";

    private static final List<String> CHARGED = List.of("\"A-1\"", "800.00");

    private static final String AUDIT = "a.b.AuditService";

    private static final String WRITE = "write()";

    private static final String TRANSACTION = "a.b.OrderService.place";

    private static final ThrownView PAID = new ThrownView("a.b.DuplicatePaymentException", "決済を受け付け済みです");

    private static final FirstCallView FIRST_CALL = new FirstCallView(ORDERS, PLACE, List.of("\"A-1\"", "1"));

    /** スタックトレースは、CLI が途中までを出すので、それより長くする。 */
    private static final ExceptionView CAUSED = new ExceptionView("java.lang.IllegalStateException", "接続できません",
            List.of("a.b.Pool.get(Pool.java:1)", "a.b.Repository.find(Repository.java:2)", "a.b.Service.load(Service.java:3)",
                    "a.b.Controller.load(Controller.java:4)", "a.b.Filter.run(Filter.java:5)", "a.b.Server.run(Server.java:6)"),
            new ExceptionView("java.net.ConnectException", "拒否されました", List.of("a.b.Socket.open(Socket.java:7)"), null));

    private final ApiJson json = new ApiJson(getClass().getClassLoader());

    /** 見本のファイルの名前と、応答。 */
    static Stream<Arguments> samples() {
        return Stream.of(
                Arguments.of("beans", new BeansView(List.of(new BeanCandidate("paymentGateway", GATEWAY)))),
                Arguments.of("comparison", comparison()),
                Arguments.of("comparison-outside", new ComparisonView(BASE, TARGET, null, List.of(), null, true, null,
                        null, List.of(rollbackPoint(ORDERS, PLACE)))),
                Arguments.of("error-candidates", new ErrorView(ErrorCode.METHOD_AMBIGUOUS, "メソッドが1つに決まりません",
                        List.of("find(int)", "find(long)"), null)),
                Arguments.of("error-exception",
                        new ErrorView(ErrorCode.INTERNAL_ERROR, "想定外の例外が発生しました", null, CAUSED)),
                Arguments.of("invocation-returned", new InvocationView.Returned(Outcome.RETURNED, "a.b.ReportService",
                        "load()", "a.b.Report", null, "a.b.Report@1a2b3c", CAUSED)),
                Arguments.of("invocation-threw",
                        new InvocationView.Threw(Outcome.THREW, "a.b.ReportService", "load()", CAUSED)),
                Arguments.of("methods", methods()),
                Arguments.of("record", record()),
                Arguments.of("record-script", script()),
                Arguments.of("recording", new RecordingView(true, List.of("password", "secret"))),
                Arguments.of("records", records()),
                Arguments.of("removed", new RemovedView(3)),
                Arguments.of("replay", replay()),
                Arguments.of("stubs", stubs()));
    }

    private static StubsView stubs() {
        return new StubsView("2026-12-26T21:30:00.123456+09:00", "1.2.3", List.of(
                new StubView(GATEWAY, CHARGE, "A-1,800.00", "receipt()\n// 2行目", 6, 3, 2,
                        "ReferenceError: receipt is not defined\n1行目", 5, null),
                // 効かない見込みは、1度でも動くか、飛ばされると消えるので、最後に失敗した理由と一緒には付かない。
                new StubView(STOCKS, FIND, null, "null", 0, 0, 0, null, 0, "final のメソッドには効きません")));
    }

    private static MethodsView methods() {
        return new MethodsView(List.of(
                new MethodView(CHARGE, "charge(String,BigDecimal)", "a.b.PaymentReceipt", GATEWAY, null, null),
                new MethodView("findById(java.lang.Object)", "findById(Object)", "java.util.Optional",
                        "org.springframework.data.repository.CrudRepository", "findById(Long)", "Optional<Stock>")));
    }

    private static RecordsView records() {
        String request = "POST /api/orders";
        return new RecordsView(List.of(
                new RecordView(TARGET, "2026-12-26T21:35:33.751+09:00", request, 500, PAID, true, 1000, null, null, null,
                        FIRST_CALL, BASE, null, null),
                new RecordView(BASE, "2026-12-26T21:35:33.654+09:00", request, 201, null, null, 11, true, true, true,
                        FIRST_CALL, null, TARGET, null)),
                new PairView(BASE, TARGET));
    }

    private static RecordView record() {
        return new RecordView(TARGET, "2026-12-26T21:35:33.751+09:00", "POST /api/orders", 500, PAID, true, 3, true, true,
                true, FIRST_CALL, null, null, List.of(rolledBack(0, AUDIT, WRITE),
                        threw(1, 0, ORDERS, PLACE, FIRST_CALL.arguments()),
                        returned(2, STOCKS, FIND, SEARCHED, "Stock{quantity=98}", true)));
    }

    /** 正常に戻った呼出し。スタブが動いていなければ、{@code replaced} は null。 */
    private static CallView returned(int index, String className, String method, List<String> arguments, String result,
            @Nullable Boolean replaced) {
        return new CallView(index, 1, className, method, arguments, Outcome.RETURNED, result, null, TRANSACTION,
                null, replaced == null ? null : true, replaced, null);
    }

    /** 例外を投げた呼出し。 */
    private static CallView threw(int index, int depth, String className, String method, List<String> arguments) {
        return new CallView(index, depth, className, method, arguments, Outcome.THREW, null, PAID, TRANSACTION, null, null,
                null, null);
    }

    /** 中で始まったトランザクションを、スタブが取り消した呼出し。 */
    private static CallView rolledBack(int index, String className, String method) {
        return new CallView(index, 0, className, method, List.of(), Outcome.RETURNED, null, null, null, true, true, false,
                true);
    }

    private static ComparisonView comparison() {
        return new ComparisonView(BASE, TARGET, true, List.of(
                new DifferenceView(Kind.VALUE, returned(4, STOCKS, FIND, SEARCHED, "Stock{quantity=99}", true),
                        returned(5, STOCKS, FIND, SEARCHED, "Stock{quantity=98}", false),
                        List.of(new PlaceView("quantity", "99", "98"), new PlaceView("lines[1]", "Line{no=2}", null)), 7,
                        null, null),
                new DifferenceView(Kind.EXCEPTION, returned(6, GATEWAY, CHARGE, CHARGED, "Receipt{no=\"PAY-1\"}", null),
                        threw(7, 1, GATEWAY, CHARGE, CHARGED), null, null, null, null),
                new DifferenceView(Kind.CALL, threw(8, 1, "a.b.Coupons", "use(int)", List.of("1")), null, null, null, 1, null),
                new DifferenceView(Kind.CALL, rolledBack(10, AUDIT, WRITE), rolledBack(9, "a.b.ErrorService", "report()"),
                        null, null, 4, 2)),
                1, null, List.of(new UncomparedView(3, "a.b.Files", "open()", "大きすぎます")), true,
                List.of(rollbackPoint(ORDERS, PLACE), rollbackPoint(AUDIT, WRITE)));
    }

    private static RollbackPointView rollbackPoint(String className, String method) {
        return new RollbackPointView(className, method, "tx.setRollbackOnly()", List.of("確定をきっかけに動く処理は動きません", "決済やメールは取り消せません"));
    }

    private static ProposedStub script() {
        return new ProposedStub(GATEWAY, CHARGE, List.of(
                new Form(ProposedStub.Kind.CONDITIONAL, "A-1,800.00", "// 注意: paidAt は含めていません\n条件つき",
                        List.of("paidAt は含めていません"), List.of("条件を絞っています")),
                new Form(ProposedStub.Kind.UNCONDITIONAL, null, "いつも", List.of(), List.of("いつも返します"))));
    }

    private static ReplayPlan replay() {
        return new ReplayPlan(List.of(
                new ReplayPlan.Stub(4, STOCKS, FIND, Kind.VALUE, false, "P-2", ProposedStub.Kind.CONDITIONAL, "見ただけ",
                        List.of(), List.of()),
                new ReplayPlan.Stub(6, GATEWAY, CHARGE, Kind.EXCEPTION, true, "A-1,800.00", ProposedStub.Kind.CONDITIONAL,
                        "// 注意: paidAt は含めていません\n条件つき", List.of("paidAt は含めていません"), List.of("ほかにも効きます")),
                new ReplayPlan.Stub(8, "a.b.OrderNumbers", "next(int)", Kind.PRESENCE, true, null,
                        ProposedStub.Kind.UNCONDITIONAL, "1", List.of(), List.of())),
                List.of(new ReplayPlan.Unavailable(9, "a.b.Files", "open()", "ストリームです")));
    }

    /** 違えば、見本のファイルと、行と、期待する内容(本物の応答)が出る。 */
    @ParameterizedTest(name = "{0}")
    @MethodSource("samples")
    void 見本は本物の応答と同じ(String name, Object view) {
        String response = JsonMapper.shared().readTree(json.format(view)).toPrettyString();
        assertThat(DIRECTORY.resolve(name + ".json")).hasContent(response);
    }

    /** 本物と比べない見本を、画面と CLI に使わせない。 */
    @Test
    void 見本はすべて本物の応答と比べる() throws IOException {
        try (Stream<Path> files = Files.list(DIRECTORY)) {
            assertThat(files.map(file -> file.getFileName().toString()))
                    .containsExactlyInAnyOrderElementsOf(samples().map(each -> each.get()[0] + ".json").toList());
        }
    }
}
