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

package cherry.sidedoor.demo.shop;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;
import static org.awaitility.Awaitility.await;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.web.client.RestClient;

import cherry.sidedoor.demo.shop.external.AlreadyRefundedException;
import cherry.sidedoor.demo.shop.external.PaymentGateway;
import cherry.sidedoor.stub.StubFileLoader;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * 注文のシナリオを、実際の HTTP で確かめる。
 *
 * <p>データベースと決済のメモリはテスト間で共有されるので、テストの前に初期の状態へ戻し、テストごとに別の注文番号と、在庫1の別の商品を使う。
 */
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
class ShopScenarioTest {

    private static final String PACKAGE = "cherry.sidedoor.demo.shop.";

    private static final String STUB = "/sidedoor/v1/stub?className={className}&method={method}";

    private static final String RECEIPT = "({paymentNo: 'PAY-STUB', orderNo: arg0, amount: arg1,"
            + " paidAt: '2026-01-02T03:04:05'})";

    private static final AtomicInteger SEQUENCE = new AtomicInteger();

    /** 状態コードと本文。 */
    private record Result(int status, JsonNode body) {
    }

    private final JsonMapper mapper = JsonMapper.builder().build();

    @LocalServerPort
    private int port;

    @Autowired
    private JdbcClient jdbc;

    @Autowired
    private StubFileLoader stubFileLoader;

    @Autowired
    private PaymentGateway paymentGateway;

    private RestClient client;

    private String orderNo = "";

    private String productCode = "";

    @BeforeEach
    void setUp() {
        client = RestClient.create("http://localhost:" + port);
        reset();
        client.post().uri("/api/shop/reset").retrieve().toBodilessEntity();
        int n = SEQUENCE.incrementAndGet();
        orderNo = "ORD-" + n;
        productCode = "T" + n;
        jdbc.sql("insert into stock (product_code, name, unit_price, quantity) values (:code, 'テスト商品', 100.00, 1)")
                .param("code", productCode).update();
    }

    @AfterEach
    void tearDown() {
        reset();
    }

    private void reset() {
        client.delete().uri("/sidedoor/v1/stubs").retrieve().toBodilessEntity();
        record(false);
        client.delete().uri("/sidedoor/v1/records").retrieve().toBodilessEntity();
    }

    private void record(boolean enabled) {
        client.put().uri("/sidedoor/v1/recording").contentType(MediaType.APPLICATION_JSON)
                .body(Map.of("enabled", enabled)).retrieve().toBodilessEntity();
    }

    private Result exchange(RestClient.RequestHeadersSpec<?> spec) {
        return spec.exchange((request, response) -> new Result(response.getStatusCode().value(),
                mapper.readTree(response.bodyTo(String.class))));
    }

    private Result get(String path, Object... variables) {
        return exchange(client.get().uri(path, variables));
    }

    private Result place(String no, String customerId, String code) {
        return exchange(client.post().uri("/api/orders").contentType(MediaType.APPLICATION_JSON)
                .body(Map.of("orderNo", no, "customerId", customerId, "productCode", code, "quantity", 1)));
    }

    private Result place() {
        return place(orderNo, "C001", productCode);
    }

    private Result placeAs(String staffId) {
        return exchange(client.post().uri("/api/orders").header("X-Staff-Id", staffId)
                .contentType(MediaType.APPLICATION_JSON).body(Map.of("orderNo", orderNo, "customerId", "C001",
                        "productCode", productCode, "quantity", 1)));
    }

    private Result shipAs(String staffId) {
        return exchange(client.post().uri("/api/shipments").header("X-Staff-Id", staffId)
                .contentType(MediaType.APPLICATION_JSON).body(Map.of("orderNo", orderNo)));
    }

    private Result cancel(String no) {
        return exchange(client.post().uri("/api/orders/{no}/cancellation", no));
    }

    private Result cancel() {
        return cancel(orderNo);
    }

    private Result review(String customerId, String code, Object rating) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("customerId", customerId);
        body.put("productCode", code);
        if (rating != null) {
            body.put("rating", rating);
        }
        return exchange(client.post().uri("/api/reviews").contentType(MediaType.APPLICATION_JSON).body(body));
    }

    private Result review(String customerId) {
        return review(customerId, productCode, 4);
    }

    private JsonNode reviews() {
        return get("/api/shop").body().get("reviews");
    }

    private Result ship(String no) {
        return exchange(client.post().uri("/api/shipments").contentType(MediaType.APPLICATION_JSON)
                .body(Map.of("orderNo", no)));
    }

    private Result ship() {
        return ship(orderNo);
    }

    private void putStub(String className, String method, String script) {
        putStub(className, method, "", script);
    }

    private void putStub(String className, String method, String name, String script) {
        client.put().uri(STUB + "&name={name}", className, method, name).contentType(MediaType.APPLICATION_JSON)
                .body(Map.of("script", script)).retrieve().toBodilessEntity();
    }

    private int stock() {
        return get("/api/stocks/{code}", productCode).body().get("quantity").asInt();
    }

    @Test
    void 注文と出荷は1回目は成功し参照のAPIで状態が見える() {
        Result placed = place();
        assertThat(placed.status()).isEqualTo(201);
        assertThat(placed.body().get("status").stringValue()).isEqualTo("ACCEPTED");
        assertThat(placed.body().get("amount").decimalValue()).isEqualByComparingTo("100");
        assertThat(stock()).isZero();
        Result found = get("/api/orders/{no}", orderNo);
        assertThat(found.status()).isEqualTo(200);
        assertThat(found.body().get("paymentNo").stringValue()).isEqualTo("PAY-" + orderNo);
        assertThat(found.body().get("trackingNo").isNull()).isTrue();

        Result shipped = ship();
        assertThat(shipped.status()).isEqualTo(201);
        assertThat(shipped.body().get("status").stringValue()).isEqualTo("SHIPPED");
        assertThat(shipped.body().get("trackingNo").stringValue()).isEqualTo("TRK-" + orderNo);
        Result after = get("/api/orders/{no}", orderNo);
        assertThat(after.body().get("status").stringValue()).isEqualTo("SHIPPED");
        assertThat(after.body().get("trackingNo").stringValue()).isEqualTo("TRK-" + orderNo);
    }

    @Test
    void 初期データが入っている() {
        Result stock = get("/api/stocks/{code}", "P001");
        assertThat(stock.status()).isEqualTo(200);
        assertThat(stock.body().get("name").stringValue()).isEqualTo("万年筆");
        assertThat(get("/api/stocks/{code}", "P002").body().get("quantity").asInt()).isEqualTo(100);
        assertThat(get("/api/orders/{no}", "NONE").status()).isEqualTo(404);
    }

    @Test
    void 同じ注文を送り直すと原因が1つずつ現れる() {
        assertThat(place().status()).isEqualTo(201);

        Result outOfStock = place();
        assertThat(outOfStock.status()).isEqualTo(409);
        assertThat(outOfStock.body().get("detail").stringValue()).contains("在庫が足りません");
        putStub(PACKAGE + "repository.StockRepository", "decrease", "1");

        Result duplicatePayment = place();
        assertThat(duplicatePayment.status()).isEqualTo(409);
        assertThat(duplicatePayment.body().get("detail").stringValue()).contains("決済を受け付け済みです");
        putStub(PACKAGE + "external.PaymentGateway", "charge", RECEIPT);

        Result duplicateKey = place();
        assertThat(duplicateKey.status()).isEqualTo(409);
        assertThat(duplicateKey.body().get("detail").stringValue()).isEqualTo("注文番号が重複しています");
        putStub(PACKAGE + "repository.OrderRepository", "insert", "null");

        assertThat(place().status()).isEqualTo(201);
    }

    @Test
    void 同じ出荷を送り直すと原因が1つずつ現れる() {
        assertThat(place().status()).isEqualTo(201);
        assertThat(ship().status()).isEqualTo(201);

        Result already = ship();
        assertThat(already.status()).isEqualTo(409);
        assertThat(already.body().get("detail").stringValue()).contains("出荷済みです");
        putStub(PACKAGE + "repository.OrderRepository", "findByOrderNo",
                "({orderNo: arg0, customerId: 'C001', productCode: '" + productCode + "', quantity: 1, amount: 100,"
                        + " status: 'ACCEPTED', paymentNo: 'PAY-X', trackingNo: null,"
                        + " orderedAt: '2026-01-02T03:04:05'})");

        Result booked = ship();
        assertThat(booked.status()).isEqualTo(409);
        assertThat(booked.body().get("detail").stringValue()).contains("集荷を予約済みです");
        putStub(PACKAGE + "external.CarrierClient", "book", "({trackingNo: 'TRK-STUB', pickupDate: '2026-01-03'})");

        Result shipped = ship();
        assertThat(shipped.status()).isEqualTo(201);
        assertThat(shipped.body().get("trackingNo").stringValue()).isEqualTo("TRK-STUB");
    }

    /** 記録が count 件になるのを待ち、新しい順の一覧を返す。 */
    private JsonNode records(int count) {
        List<JsonNode> holder = new ArrayList<>();
        await().untilAsserted(() -> {
            JsonNode records = get("/sidedoor/v1/records").body().get("records");
            assertThat(records).hasSize(count);
            holder.add(records);
        });
        return holder.get(holder.size() - 1);
    }

    private static long baseId(JsonNode records) {
        return records.get(records.size() - 1).get("id").asLong();
    }

    /** 1回目(成功。一覧の最後)を base、最新を target として比べる。 */
    private JsonNode compare(JsonNode records) {
        return get("/sidedoor/v1/comparison?base={base}&target={target}", baseId(records),
                records.get(0).get("id").asLong()).body();
    }

    /** 違いの一覧の位置から、base 側の呼出しに、記録から作ったスクリプトのスタブを登録する。 */
    private void register(JsonNode records, JsonNode comparison, int difference) {
        JsonNode side = comparison.get("differences").get(difference).get("base");
        Result script = get("/sidedoor/v1/record-script?id={id}&call={call}", baseId(records),
                side.get("index").asInt());
        assertThat(script.status()).isEqualTo(200);
        putStub(script.body().get("className").stringValue(), script.body().get("method").stringValue(),
                script.body().at("/forms/0/script").stringValue());
    }

    private static String name(JsonNode side) {
        return side.get("className").stringValue().replaceFirst(".*\\.", "") + "."
                + side.get("method").stringValue().replaceFirst("\\(.*", "");
    }

    private static String suggested(JsonNode comparison) {
        return name(comparison.get("differences").get(comparison.get("suggested").asInt()).get("base"));
    }

    @Test
    void 記録を比べると候補が注文の原因の順に挙がり記録から作ったスクリプトで次へ進む() {
        record(true);
        assertThat(place().status()).isEqualTo(201);
        assertThat(place().status()).isEqualTo(409);

        JsonNode records = records(2);
        JsonNode comparison = compare(records);
        assertThat(comparison.get("rollbackPoints")).anySatisfy(p -> {
            assertThat(p.get("className").stringValue()).isEqualTo(PACKAGE + "service.OrderService");
            assertThat(p.get("method").stringValue()).startsWith("place(");
        });
        List<String> suggestions = new ArrayList<>();
        for (int step = 1; step <= 3; step++) {
            suggestions.add(suggested(comparison));
            register(records, comparison, comparison.get("suggested").asInt());
            if (step < 3) {
                assertThat(place().status()).isEqualTo(409);
                records = records(step + 2);
                comparison = compare(records);
            }
        }
        assertThat(suggestions).containsExactly("StockRepository.decrease", "PaymentGateway.charge",
                "OrderRepository.insert");
        assertThat(place().status()).isEqualTo(201);
    }

    /** 勧められたスタブをまとめて登録し、その名前を返す。 */
    private List<String> replay(JsonNode records, boolean compared) {
        Result plan = get("/sidedoor/v1/replay?base=" + baseId(records)
                + (compared ? "&target=" + records.get(0).get("id").asLong() : ""));
        assertThat(plan.status()).as(plan.body().toString()).isEqualTo(200);
        assertThat(plan.body().get("unavailable")).isEmpty();
        List<JsonNode> stubs = plan.body().get("stubs").valueStream().filter(each -> each.get("recommended").asBoolean())
                .toList();
        for (JsonNode stub : stubs) {
            assertThat(stub.get("notes")).as(stub.toString()).isEmpty();
            putStub(stub.get("className").stringValue(), stub.get("method").stringValue(),
                    stub.get("name").stringValue(), stub.get("script").stringValue());
        }
        return stubs.stream().map(ShopScenarioTest::name).toList();
    }

    /** 在庫が1個なので、原因が3つ重なる。1つずつ直すと、3回送り直すことになる。 */
    @Test
    void 成功した記録をまとめてスタブにすると1回の登録で何度でも成功する() {
        record(true);
        assertThat(place().status()).isEqualTo(201);
        assertThat(place().status()).isEqualTo(409);
        // 顧客と商品の参照は、失敗の原因ではないので、差し替えない。
        assertThat(replay(records(2), true)).containsExactly("StockRepository.decrease", "PaymentGateway.charge",
                "OrderRepository.insert", "MailClient.send");
        for (int i = 0; i < 3; i++) {
            assertThat(place().status()).isEqualTo(201);
        }
        assertThat(stock()).isZero();
    }

    @Test
    void 出荷と評価と取消しも成功した記録をまとめてスタブにすれば何度でも成功する() {
        place();
        repeat(this::ship, 201);
        repeat(() -> review("C001"), 201);
        // 出荷した注文は取り消せないので、別の注文で試す。
        jdbc.sql("update stock set quantity = 1 where product_code = :code").param("code", productCode).update();
        orderNo += "-2";
        assertThat(place().status()).isEqualTo(201);
        repeat(this::cancel, 200);
    }

    private void repeat(Supplier<Result> request, int status) {
        reset();
        record(true);
        Result first = request.get();
        assertThat(first.status()).isEqualTo(status);
        assertThat(request.get().status()).isEqualTo(409);
        replay(records(2), true);
        for (int i = 0; i < 3; i++) {
            assertThat(request.get()).isEqualTo(first);
        }
        reset();
    }

    /** 失敗を待たずに、成功した記録だけから作る。 */
    @Test
    void 成功した記録だけからまとめてスタブにしても何度でも成功し在庫は減らない() {
        record(true);
        assertThat(place().status()).isEqualTo(201);
        assertThat(replay(records(1), false)).contains("CustomerRepository.findById", "OrderRepository.insert");
        for (int i = 0; i < 3; i++) {
            assertThat(place().status()).isEqualTo(201);
        }
        assertThat(get("/api/shop").body().get("orders")).hasSize(1);
    }

    /** 記録の中の、名前で指定した呼出しから、スクリプトを作る。 */
    private JsonNode recordScript(JsonNode record, String name) {
        long id = record.get("id").asLong();
        JsonNode call = get("/sidedoor/v1/record?id={id}", id).body().get("calls").valueStream()
                .filter(each -> name(each).equals(name)).findFirst().orElseThrow();
        JsonNode script = get("/sidedoor/v1/record-script?id={id}&call={call}", id, call.get("index").asInt()).body();
        assertThat(form(script, "CONDITIONAL").get("notes")).isEmpty();
        return script;
    }

    private static JsonNode form(JsonNode script, String form) {
        return script.get("forms").valueStream().filter(each -> each.get("form").stringValue().equals(form)).findFirst()
                .orElseThrow();
    }

    /** {@link #recordScript} のスタブを登録し、そのスクリプトを返す。 */
    private String register(JsonNode record, String name) {
        JsonNode script = recordScript(record, name);
        JsonNode conditional = form(script, "CONDITIONAL");
        putStub(script.get("className").stringValue(), script.get("method").stringValue(),
                conditional.get("name").stringValue(), conditional.get("script").stringValue());
        return conditional.get("script").stringValue();
    }

    @Test
    void 記録から作ったスタブを残しても別の注文は登録され同じ注文だけが登録を飛ばす() {
        record(true);
        assertThat(place().status()).isEqualTo(201);
        JsonNode record = records(1).get(0);
        register(record, "StockRepository.decrease");
        register(record, "PaymentGateway.charge");
        // 金額や注文の日時のように、処理の途中で決まる値では見分けない。
        assertThat(register(record, "OrderRepository.insert")).endsWith("""
                // arg0 は、orderNo、customerId、productCode、quantity で見分けています
                const recorded = () => {
                  if (arg0?.orderNo?.() === "%s"
                      && arg0?.customerId?.() === "C001"
                      && arg0?.productCode?.() === "%s"
                      && arg0?.quantity?.() === 1) return undefined
                  return proceed()  // 記録にない引数では、次のスタブか元の処理へ進む
                }
                recorded()""".formatted(orderNo, productCode));

        // 登録を飛ばしたことが分かるよう、注文を消しておく。
        jdbc.sql("delete from orders where order_no = :orderNo").param("orderNo", orderNo).update();
        assertThat(place().status()).isEqualTo(201);
        assertThat(get("/api/orders/{no}", orderNo).status()).isEqualTo(404);

        String otherNo = orderNo + "-2";
        String otherCode = productCode + "-2";
        addStock(otherCode, 1);
        assertThat(place(otherNo, "C001", otherCode).status()).isEqualTo(201);
        Result found = get("/api/orders/{no}", otherNo);
        assertThat(found.status()).isEqualTo(200);
        assertThat(found.body().get("productCode").stringValue()).isEqualTo(otherCode);
        assertThat(found.body().get("paymentNo").stringValue()).isEqualTo("PAY-" + otherNo);
        assertThat(get("/api/stocks/{code}", otherCode).body().get("quantity").asInt()).isZero();
        // 本当に登録したので、もう一度送れば失敗する。
        assertThat(place(otherNo, "C001", otherCode).status()).isEqualTo(409);
    }

    /** 在庫を減らす処理は注文番号を受け取らないので、同じ商品の別の注文でも、減らさずに成功したことになる。 */
    @Test
    void 注文番号を受け取らない呼出しのスクリプトは別の注文にも効くことを知らせる() {
        record(true);
        assertThat(place().status()).isEqualTo(201);
        JsonNode record = records(1).get(0);
        assertThat(form(recordScript(record, "StockRepository.decrease"), "CONDITIONAL").get("warnings").valueStream()
                .map(JsonNode::stringValue)).containsExactly("引数に orderNo(%s)、customerId(C001)が見当たらないので、"
                        .formatted(orderNo) + "引数の同じ呼出しなら、ほかのリクエストにもこの結果を返します");
        // 注文番号で見分けられれば、顧客や商品がなくても知らせない。
        for (String name : List.of("PaymentGateway.charge", "OrderRepository.insert", "MailClient.send")) {
            assertThat(form(recordScript(record, name), "CONDITIONAL").get("warnings")).as(name).isEmpty();
        }

        register(record, "StockRepository.decrease");
        assertThat(place(orderNo + "-2", "C001", productCode).status()).as("在庫は1つ").isEqualTo(201);
    }

    /** 途中のサービスを差し替えた後も、次の原因だけが見える。 */
    @Test
    void サービスを差し替えると中の呼出しがなくなったことは違いに並ばない() {
        record(true);
        assertThat(place().status()).isEqualTo(201);
        register(records(1).get(0), "StockService.reserve");
        assertThat(place().status()).isEqualTo(409);
        JsonNode comparison = compare(records(2));
        assertThat(suggested(comparison)).isEqualTo("PaymentGateway.charge");
        assertThat(comparison.get("differences").valueStream()
                .map(each -> name(each.get(each.has("base") ? "base" : "target"))))
                .containsExactly("PaymentGateway.charge", "PaymentService.pay", "OrderRepository.insert",
                        "OrderService.place");
        assertThat(comparison.has("uncompared")).isFalse();
    }

    private void addStock(String code, int quantity) {
        jdbc.sql("insert into stock (product_code, name, unit_price, quantity) values (:code, 'ほかの商品', 200.00, :quantity)")
                .param("code", code).param("quantity", quantity).update();
    }

    @Test
    void 二つの注文の決済のスタブを書き足してまとめるとどちらの注文も次へ進む() {
        String code = productCode + "-many";
        addStock(code, 100);
        List<String> orders = List.of(orderNo, orderNo + "-2");
        record(true);
        for (String no : orders) {
            assertThat(place(no, "C001", code).status()).isEqualTo(201);
        }
        JsonNode records = records(2);
        record(false);
        for (String no : orders) {
            assertThat(place(no, "C001", code).body().get("detail").stringValue()).contains("決済を受け付け済みです");
        }

        for (String name : List.of("PaymentGateway.charge", "OrderRepository.insert")) {
            // 名前が違うので、先に登録した注文の分も残る。
            register(records.get(1), name);
            register(records.get(0), name);
            for (String no : orders) {
                Result result = place(no, "C001", code);
                if (name.equals("PaymentGateway.charge")) {
                    assertThat(result.status()).isEqualTo(409);
                    assertThat(result.body().get("detail").stringValue()).doesNotContain("決済");
                } else {
                    assertThat(result.status()).isEqualTo(201);
                    assertThat(result.body().get("paymentNo").stringValue()).isEqualTo("PAY-" + no);
                }
            }
        }

        // ほかの注文は、本当に登録される。
        assertThat(place(orderNo + "-3", "C001", code).status()).isEqualTo(201);
        assertThat(get("/api/orders/{no}", orderNo + "-3").status()).isEqualTo(200);
        assertThat(place(orderNo + "-3", "C001", code).status()).isEqualTo(409);
    }

    @Test
    void 条件付きのスタブが元の処理に任せた別の注文は差し替えていないと記録する() {
        String otherCode = productCode + "-2";
        addStock(otherCode, 1);
        record(true);
        assertThat(place().status()).isEqualTo(201);
        JsonNode first = records(1).get(0);
        assertThat(first.has("stubbed")).isFalse();
        assertThat(first.has("replaced")).isFalse();
        for (String name : List.of("StockRepository.decrease", "PaymentGateway.charge", "OrderRepository.insert")) {
            register(first, name);
        }

        assertThat(place().status()).isEqualTo(201);
        assertThat(place(orderNo + "-2", "C001", otherCode).status()).isEqualTo(201);
        JsonNode records = records(3);
        JsonNode other = records.get(0);
        assertThat(other.at("/firstCall/arguments/0").stringValue()).contains(orderNo + "-2");
        assertThat(other.get("stubbed").booleanValue()).isTrue();
        assertThat(other.get("replaced").booleanValue()).isFalse();
        assertThat(records.get(1).get("replaced").booleanValue()).isTrue();
    }

    @Test
    void 記録を比べると出荷では候補が末端のfindByOrderNoになりshipは違いの一覧に現れる() {
        assertThat(place().status()).isEqualTo(201);
        record(true);
        assertThat(ship().status()).isEqualTo(201);
        assertThat(ship().status()).isEqualTo(409);

        JsonNode records = records(2);
        JsonNode comparison = compare(records);
        // 例外を投げた ship も違いに現れるが、末端の findByOrderNo の違いの結果なので、候補にはならない。
        assertThat(comparison.get("differences")).anySatisfy(d -> {
            assertThat(d.get("kind").stringValue()).isEqualTo("EXCEPTION");
            assertThat(name(d.get("target"))).isEqualTo("ShipmentService.ship");
        });
        int leaf = comparison.get("suggested").asInt();
        assertThat(name(comparison.get("differences").get(leaf).get("base")))
                .isEqualTo("OrderRepository.findByOrderNo");
        register(records, comparison, leaf);

        assertThat(ship().status()).isEqualTo(409);
        records = records(3);
        comparison = compare(records);
        assertThat(suggested(comparison)).isEqualTo("CarrierClient.book");
        register(records, comparison, comparison.get("suggested").asInt());
        assertThat(ship().status()).isEqualTo(201);
    }

    private int load(String directory) throws IOException {
        return stubFileLoader.load(Path.of("shop-stubs", directory)).size();
    }

    /** 登録された注文の、金額と決済番号と商品を確かめる。 */
    private void assertRegistered(String no, String code, int amount) {
        Result found = get("/api/orders/{no}", no);
        assertThat(found.status()).isEqualTo(200);
        assertThat(found.body().get("productCode").stringValue()).isEqualTo(code);
        assertThat(found.body().get("amount").decimalValue()).isEqualByComparingTo(String.valueOf(amount));
        assertThat(found.body().get("paymentNo").stringValue()).isEqualTo("PAY-" + no);
    }

    @Test
    void leafのスタブでは初めての注文が本当に登録され送り直しも成功する() throws IOException {
        assertThat(load("leaf")).isEqualTo(4);
        Result first = place();
        assertThat(first.status()).isEqualTo(201);
        assertThat(first.body().get("amount").decimalValue()).isEqualByComparingTo("100");
        assertRegistered(orderNo, productCode, 100);
        assertThat(stock()).isZero();
        for (int i = 0; i < 2; i++) {
            assertThat(place().status()).isEqualTo(201);
        }
        // 送り直しでは、在庫は減らず、注文も増えない。
        assertThat(stock()).isZero();
        assertRegistered(orderNo, productCode, 100);
        assertThat(get("/api/shop").body().get("orders")).hasSize(1);
    }

    @Test
    void leafのスタブは別の例外をそのまま投げる() throws IOException {
        assertThat(load("leaf")).isEqualTo(4);
        assertThat(place(orderNo, "C001", "X999").status()).isEqualTo(404);
        assertThat(place(orderNo, "C999", productCode).status()).isEqualTo(404);
        assertThat(stock()).isEqualTo(1);
    }

    @Test
    void serviceのスタブでは初めての注文が正しい商品と金額で登録され在庫と決済は動かず送り直しも成功する()
            throws IOException {
        assertThat(load("service")).isEqualTo(3);
        Result first = place();
        assertThat(first.status()).isEqualTo(201);
        assertThat(first.body().get("amount").decimalValue()).isEqualByComparingTo("100");
        assertRegistered(orderNo, productCode, 100);
        // reserve は在庫を減らさない。
        assertThat(stock()).isEqualTo(1);
        for (int i = 0; i < 2; i++) {
            assertThat(place().status()).isEqualTo(201);
        }
        assertThat(stock()).isEqualTo(1);
        assertThat(get("/api/shop").body().get("orders")).hasSize(1);
        // 別の注文番号でも、同じ商品を登録できる(在庫は減らない)。
        assertThat(place(orderNo + "-b", "C001", productCode).status()).isEqualTo(201);
    }

    /** 横取り点の外のメソッドにも登録はできるが、動かないので、回数が増えない。 */
    @Test
    void 動いたスタブの回数だけが増える() {
        putStub(PACKAGE + "admin.ShopAdmin", "snapshot", "({customers: [], stocks: [], orders: []})");
        putStub(PACKAGE + "external.MailClient", "send", "undefined");
        assertThat(place().status()).isEqualTo(201);
        assertThat(get("/api/shop").body().get("orders")).hasSize(1);
        assertThat(get("/sidedoor/v1/stubs").body().get("stubs"))
                .extracting(stub -> stub.get("method").stringValue().replaceFirst("\\(.*", ""),
                        stub -> stub.get("runs").intValue())
                .containsExactly(tuple("snapshot", 0), tuple("send", 1));
    }

    @Test
    void rollbackのスタブでは初めての注文も送り直しも成功し在庫も注文も変わらない() throws IOException {
        assertThat(load("rollback")).isEqualTo(5);
        for (int i = 0; i < 3; i++) {
            Result placed = place();
            assertThat(placed.status()).isEqualTo(201);
            assertThat(placed.body().get("orderNo").stringValue()).isEqualTo(orderNo);
        }
        assertThat(stock()).isEqualTo(1);
        assertThat(get("/api/orders/{no}", orderNo).status()).isEqualTo(404);
        assertThat(get("/api/shop").body().get("orders")).isEmpty();
    }

    @Test
    void rollbackのスタブを外すと同じ注文番号の注文が本当に登録される() throws IOException {
        assertThat(load("rollback")).isEqualTo(5);
        assertThat(place().status()).isEqualTo(201);
        assertThat(place().status()).isEqualTo(201);
        client.delete().uri("/sidedoor/v1/stubs").retrieve().toBodilessEntity();
        // 決済が動いていれば、同じ注文番号は決済済みで 409 になる。
        Result placed = place();
        assertThat(placed.status()).isEqualTo(201);
        assertRegistered(orderNo, productCode, 100);
        assertThat(stock()).isZero();
    }

    @Test
    void rollbackのスタブの間は決済とメールの元の処理が動かない() throws IOException {
        assertThat(load("rollback")).isEqualTo(5);
        record(true);
        assertThat(place().status()).isEqualTo(201);
        JsonNode record = records(1).get(0);
        JsonNode calls = get("/sidedoor/v1/record?id={id}", record.get("id").asLong()).body().get("calls");
        for (String name : List.of("PaymentGateway.charge", "MailClient.send")) {
            assertThat(calls).filteredOn(call -> name(call).equals(name)).singleElement().satisfies(call -> {
                assertThat(call.get("stubbed").booleanValue()).isTrue();
                assertThat(call.get("replaced").booleanValue()).isTrue();
            });
        }
    }

    @Test
    void rollbackのスタブを当てた注文の記録には更新が残らない印が付き外した注文には付かない() throws IOException {
        assertThat(load("rollback")).isEqualTo(5);
        record(true);
        assertThat(place().status()).isEqualTo(201);
        JsonNode cancelled = records(1).get(0);
        assertThat(cancelled.get("rolledBack").booleanValue()).isTrue();
        assertThat(rolledBack(cancelled)).containsExactly("OrderService.place");

        client.delete().uri("/sidedoor/v1/stubs").retrieve().toBodilessEntity();
        assertThat(place().status()).isEqualTo(201);
        JsonNode registered = records(2).get(0);
        assertThat(registered.has("rolledBack")).isFalse();
        assertThat(rolledBack(registered)).isEmpty();
    }

    /** 更新が残らない印の付いた呼出し。 */
    private List<String> rolledBack(JsonNode record) {
        return get("/sidedoor/v1/record?id={id}", record.get("id").asLong()).body().get("calls").valueStream()
                .filter(call -> call.has("rolledBack")).map(ShopScenarioTest::name).toList();
    }

    private Result placeWith(Map<String, Object> body) {
        return exchange(client.post().uri("/api/orders").contentType(MediaType.APPLICATION_JSON).body(body));
    }

    private Map<String, Object> order(Object no, Object customer, Object code, Object quantity) {
        Map<String, Object> body = new LinkedHashMap<>();
        if (no != null) {
            body.put("orderNo", no);
        }
        if (customer != null) {
            body.put("customerId", customer);
        }
        if (code != null) {
            body.put("productCode", code);
        }
        if (quantity != null) {
            body.put("quantity", quantity);
        }
        return body;
    }

    private void assertRejected(Result result, String... reasons) {
        assertThat(result.status()).isEqualTo(400);
        assertThat(result.body().get("detail").stringValue()).isEqualTo(String.join("。", reasons));
        assertThat(stock()).isEqualTo(1);
        assertThat(get("/api/shop").body().get("orders")).isEmpty();
    }

    @Test
    void 数量が1未満の注文は400になる() {
        assertRejected(placeWith(order(orderNo, "C001", productCode, 0)), "数量は1以上にしてください");
        assertRejected(placeWith(order(orderNo, "C001", productCode, -1)), "数量は1以上にしてください");
        assertRejected(placeWith(order(orderNo, "C001", productCode, null)), "数量は1以上にしてください");
    }

    @Test
    void 注文番号がない空白または41文字の注文は400になる() {
        assertRejected(placeWith(order(null, "C001", productCode, 1)), "注文番号を指定してください");
        assertRejected(placeWith(order("", "C001", productCode, 1)), "注文番号を指定してください");
        assertRejected(placeWith(order("   ", "C001", productCode, 1)), "注文番号を指定してください");
        assertRejected(placeWith(order("A".repeat(41), "C001", productCode, 1)), "注文番号は40文字以内にしてください");
    }

    @Test
    void 顧客または商品がない注文は400になる() {
        assertRejected(placeWith(order(orderNo, null, productCode, 1)), "顧客を指定してください");
        assertRejected(placeWith(order(orderNo, " ", productCode, 1)), "顧客を指定してください");
        assertRejected(placeWith(order(orderNo, "C001", null, 1)), "商品を指定してください");
        assertRejected(placeWith(order(orderNo, "C001", "", 1)), "商品を指定してください");
    }

    @Test
    void 複数の誤りの理由は項目の宣言の順に並ぶ() {
        String expected = "注文番号を指定してください。顧客を指定してください。商品を指定してください。数量は1以上にしてください";
        for (int i = 0; i < 3; i++) {
            assertRejected(placeWith(order(null, null, null, 0)), expected);
        }
        assertRejected(placeWith(order(" ".repeat(41), "C001", productCode, -5)), "注文番号は40文字以内にしてください",
                "注文番号を指定してください", "数量は1以上にしてください");
    }

    @Test
    void 出荷の注文番号がないか不正なら400になる() {
        for (Object no : new Object[] { null, "", "  " }) {
            Map<String, Object> body = new LinkedHashMap<>();
            if (no != null) {
                body.put("orderNo", no);
            }
            Result result = exchange(client.post().uri("/api/shipments").contentType(MediaType.APPLICATION_JSON)
                    .body(body));
            assertThat(result.status()).isEqualTo(400);
            assertThat(result.body().get("detail").stringValue()).isEqualTo("注文番号を指定してください");
        }
        assertThat(ship("A".repeat(41)).body().get("detail").stringValue()).isEqualTo("注文番号は40文字以内にしてください");
        assertThat(ship("A".repeat(41)).status()).isEqualTo(400);
        assertThat(get("/api/shop").body().get("orders")).isEmpty();
    }

    @Test
    void 注文番号は40文字ちょうどなら通る() {
        String no = "N".repeat(40);
        assertThat(place(no, "C001", productCode).status()).isEqualTo(201);
        assertThat(ship(no).status()).isEqualTo(201);
    }

    @Test
    void 存在しない顧客と商品と注文は404になる() {
        Result customer = place(orderNo, "C999", productCode);
        assertThat(customer.status()).isEqualTo(404);
        assertThat(customer.body().get("detail").stringValue()).contains("C999");
        assertThat(place(orderNo, "C001", "X999").status()).isEqualTo(404);
        assertThat(get("/api/orders/{no}", "NONE").status()).isEqualTo(404);
        assertThat(get("/api/stocks/{code}", "NONE").status()).isEqualTo(404);
        assertThat(ship("NONE").status()).isEqualTo(404);
        assertThat(stock()).isEqualTo(1);
    }

    @Test
    void 操作する人のヘッダがなければ確かめずに今までどおり動く() {
        record(true);
        assertThat(place().status()).isEqualTo(201);
        assertThat(ship().status()).isEqualTo(201);
        JsonNode records = records(2);
        for (JsonNode record : records) {
            JsonNode calls = get("/sidedoor/v1/record?id={id}", record.get("id").asLong()).body().get("calls");
            assertThat(calls.valueStream().map(c -> c.get("className").stringValue()))
                    .noneMatch(name -> name.endsWith("StaffService") || name.endsWith("StaffRepository"));
        }
    }

    @Test
    void 操作する人を付けると注文の前に確かめ記録の最初の呼出しは注文になる() {
        record(true);
        assertThat(placeAs("S001").status()).isEqualTo(201);
        JsonNode record = records(1).get(0);
        JsonNode calls = get("/sidedoor/v1/record?id={id}", record.get("id").asLong()).body().get("calls");
        assertThat(calls.get(0).get("className").stringValue()).isEqualTo(PACKAGE + "service.StaffService");
        assertThat(calls.get(0).get("method").stringValue()).startsWith("require");
        assertThat(calls.get(0).get("arguments").get(0).stringValue()).contains("S001");
        assertThat(calls.get(1).get("className").stringValue()).isEqualTo(PACKAGE + "repository.StaffRepository");
        assertThat(calls.get(1).get("method").stringValue()).startsWith("findById");
        assertThat(record.at("/firstCall/className").stringValue()).isEqualTo(PACKAGE + "service.OrderService");
        assertThat(record.at("/firstCall/method").stringValue()).startsWith("place");
    }

    @Test
    void いない人は401で注文は登録されない() {
        Result unknown = placeAs("S999");
        assertThat(unknown.status()).isEqualTo(401);
        assertThat(unknown.body().get("detail").stringValue()).contains("S999");
        assertThat(get("/api/orders/{no}", orderNo).status()).isEqualTo(404);
        assertThat(stock()).isEqualTo(1);
    }

    @Test
    void 出荷でも操作する人を確かめる() {
        assertThat(place().status()).isEqualTo(201);
        Result unknown = shipAs("S999");
        assertThat(unknown.status()).isEqualTo(401);
        assertThat(get("/api/orders/{no}", orderNo).body().get("status").stringValue()).isEqualTo("ACCEPTED");
        Result shipped = shipAs("S002");
        assertThat(shipped.status()).isEqualTo(201);
        assertThat(shipped.body().get("status").stringValue()).isEqualTo("SHIPPED");
    }

    @Test
    void 取り消すと在庫が戻り状態が取消し済みになり返金される() {
        assertThat(place().status()).isEqualTo(201);
        assertThat(stock()).isZero();

        Result cancelled = cancel();
        assertThat(cancelled.status()).isEqualTo(200);
        assertThat(cancelled.body().get("status").stringValue()).isEqualTo("CANCELLED");
        assertThat(stock()).isEqualTo(1);
        assertThat(get("/api/orders/{no}", orderNo).body().get("status").stringValue()).isEqualTo("CANCELLED");
        // 返金済みなので、同じ番号の決済は受け付けていない(もう一度返金しようとしても失敗する)。
        assertThatThrownBy(() -> paymentGateway.refund(orderNo)).isInstanceOf(AlreadyRefundedException.class);
    }

    @Test
    void 取消しの2回目は409で比べると候補がfindByOrderNoになり更新を取り消す場所が1件挙がる() {
        assertThat(place().status()).isEqualTo(201);
        record(true);
        assertThat(cancel().status()).isEqualTo(200);
        Result again = cancel();
        assertThat(again.status()).isEqualTo(409);
        assertThat(again.body().get("detail").stringValue()).contains("取消し済み");

        JsonNode records = records(2);
        JsonNode comparison = compare(records);
        assertThat(suggested(comparison)).isEqualTo("OrderRepository.findByOrderNo");
        assertThat(comparison.get("rollbackPoints")).hasSize(1).singleElement().satisfies(p -> {
            assertThat(p.get("className").stringValue()).isEqualTo(PACKAGE + "service.CancellationService");
            assertThat(p.get("method").stringValue()).isEqualTo("cancel(java.lang.String)");
            assertThat(p.get("warnings").toString()).contains("確定をきっかけに動く処理");
        });
    }

    @Test
    void rollbackのスタブでは取消しを何度送っても成功し注文と在庫は変わらず記録に印が付く() throws IOException {
        assertThat(place().status()).isEqualTo(201);
        assertThat(load("rollback")).isEqualTo(5);
        record(true);
        for (int i = 0; i < 3; i++) {
            Result cancelled = cancel();
            assertThat(cancelled.status()).isEqualTo(200);
            assertThat(cancelled.body().get("status").stringValue()).isEqualTo("CANCELLED");
        }
        JsonNode records = records(3);
        for (JsonNode record : records) {
            assertThat(record.get("rolledBack").booleanValue()).isTrue();
            assertThat(rolledBack(record)).contains("CancellationService.cancel");
        }
        record(false);
        assertThat(get("/api/orders/{no}", orderNo).body().get("status").stringValue()).isEqualTo("ACCEPTED");
        assertThat(stock()).isZero();
    }

    @Test
    void 出荷済みと取消し済みとない注文番号は取り消せない() {
        assertThat(cancel("NONE").status()).isEqualTo(404);

        assertThat(place().status()).isEqualTo(201);
        assertThat(ship().status()).isEqualTo(201);
        Result shipped = cancel();
        assertThat(shipped.status()).isEqualTo(409);
        assertThat(shipped.body().get("detail").stringValue()).contains("出荷済み");
        assertThat(get("/api/orders/{no}", orderNo).body().get("status").stringValue()).isEqualTo("SHIPPED");
        assertThat(stock()).isZero();

        String second = orderNo + "-2";
        String code = productCode + "-2";
        jdbc.sql("insert into stock (product_code, name, unit_price, quantity) values (:code, 'テスト商品', 100.00, 1)")
                .param("code", code).update();
        assertThat(place(second, "C001", code).status()).isEqualTo(201);
        assertThat(cancel(second).status()).isEqualTo(200);
        Result again = cancel(second);
        assertThat(again.status()).isEqualTo(409);
        assertThat(again.body().get("detail").stringValue()).contains("取消し済み");
    }

    @Test
    void 取り消した注文は出荷できない() {
        assertThat(place().status()).isEqualTo(201);
        assertThat(cancel().status()).isEqualTo(200);
        Result shipped = ship();
        assertThat(shipped.status()).isEqualTo(409);
        assertThat(shipped.body().get("detail").stringValue()).contains("取消し済み");
        assertThat(get("/api/orders/{no}", orderNo).body().get("trackingNo").isNull()).isTrue();
    }

    @Test
    void 評価は1回目は201で2回目は例外ではなく結果の型で409になる() {
        Result first = review("C001");
        assertThat(first.status()).isEqualTo(201);
        assertThat(first.body().get("rating").asInt()).isEqualTo(4);
        Result again = review("C001");
        assertThat(again.status()).isEqualTo(409);
        assertThat(again.body().get("detail").stringValue()).isEqualTo("評価済みです: C001 " + productCode);
        assertThat(review("C002").status()).isEqualTo(201);
        assertThat(reviews()).hasSize(2);
    }

    @Test
    void 評価を比べると候補がinsertになり記録から作ったスクリプトのスタブで何度でも201になる() {
        record(true);
        assertThat(review("C001").status()).isEqualTo(201);
        assertThat(review("C001").status()).isEqualTo(409);

        JsonNode records = records(2);
        JsonNode comparison = compare(records);
        assertThat(suggested(comparison)).isEqualTo("ReviewRepository.insert");
        String script = register(records.get(1), "ReviewRepository.insert");
        assertThat(script).contains("make(");

        for (int i = 0; i < 3; i++) {
            assertThat(review("C001").status()).isEqualTo(201);
        }
        // 別の顧客の評価は、スタブを素通りして本当に登録される。
        assertThat(review("C002").status()).isEqualTo(201);
        assertThat(reviews()).extracting(r -> r.get("customerId").stringValue()).containsExactly("C001", "C002");
        // C002 には、スタブの条件が当たらないので、2回目は本当に評価済みになる。
        assertThat(review("C002").status()).isEqualTo(409);
        assertThat(reviews()).hasSize(2);
    }

    @Test
    void leafのスタブでは評価を何度送っても201になる() throws IOException {
        assertThat(load("leaf")).isEqualTo(4);
        for (int i = 0; i < 3; i++) {
            Result posted = review("C001");
            assertThat(posted.status()).isEqualTo(201);
            assertThat(posted.body().get("customerId").stringValue()).isEqualTo("C001");
            assertThat(posted.body().get("rating").asInt()).isEqualTo(4);
        }
        assertThat(reviews()).hasSize(1);
    }

    @Test
    void 評価の入力の誤りは400でない顧客と商品は404になる() {
        Result missing = review("C001", productCode, null);
        assertThat(missing.status()).isEqualTo(400);
        assertThat(missing.body().get("detail").stringValue()).isEqualTo("評価は1から5にしてください");
        assertThat(review("C001", productCode, 0).status()).isEqualTo(400);
        assertThat(review("C001", productCode, 6).status()).isEqualTo(400);
        assertThat(review("", productCode, 3).status()).isEqualTo(400);
        assertThat(review("C001", " ", 3).status()).isEqualTo(400);
        assertThat(review("C999", productCode, 3).status()).isEqualTo(404);
        assertThat(review("C001", "X999", 3).status()).isEqualTo(404);
        assertThat(reviews()).isEmpty();
    }

    @Test
    void 初期の状態に戻すと評価が消え同じ評価をまた登録できる() {
        assertThat(review("C001").status()).isEqualTo(201);
        assertThat(reviews()).hasSize(1);
        assertThat(exchange(client.post().uri("/api/shop/reset")).body().get("reviews")).isEmpty();
        assertThat(reviews()).isEmpty();
        assertThat(review("C001", "P002", 5).status()).isEqualTo(201);
        assertThat(review("C001", "P002", 5).status()).isEqualTo(409);
    }
}
