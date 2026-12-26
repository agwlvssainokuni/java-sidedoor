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
import static org.awaitility.Awaitility.await;

import java.time.Duration;
import java.util.Map;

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

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * 画面のための一覧と初期化と、画面そのものを、実際の HTTP で確かめる。
 *
 * <p>共有のデータベースを書き換えるので、テストの前後に初期の状態へ戻す。
 */
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
class ShopAdminTest {

    private static final String PACKAGE = "cherry.sidedoor.demo.shop.";

    private static final String STUB = "/sidedoor/v1/stub?className={className}&method={method}";

    private final JsonMapper mapper = JsonMapper.builder().build();

    @LocalServerPort
    private int port;

    @Autowired
    private JdbcClient jdbc;

    private RestClient client;

    @BeforeEach
    void setUp() {
        client = RestClient.create("http://localhost:" + port);
        clean();
    }

    @AfterEach
    void tearDown() {
        clean();
    }

    private void clean() {
        client.delete().uri("/sidedoor/v1/stubs").retrieve().toBodilessEntity();
        record(false);
        client.delete().uri("/sidedoor/v1/records").retrieve().toBodilessEntity();
        client.post().uri("/api/shop/reset").retrieve().toBodilessEntity();
    }

    private void record(boolean enabled) {
        client.put().uri("/sidedoor/v1/recording").contentType(MediaType.APPLICATION_JSON)
                .body(Map.of("enabled", enabled)).retrieve().toBodilessEntity();
    }

    private JsonNode get(String path) {
        return mapper.readTree(client.get().uri(path).retrieve().body(String.class));
    }

    private int post(String path, Map<String, Object> body) {
        return client.post().uri(path).contentType(MediaType.APPLICATION_JSON).body(body)
                .exchange((request, response) -> response.getStatusCode().value());
    }

    private int place(String orderNo) {
        return post("/api/orders", Map.of("orderNo", orderNo, "customerId", "C001", "productCode", "P001",
                "quantity", 1));
    }

    private int ship(String orderNo) {
        return post("/api/shipments", Map.of("orderNo", orderNo));
    }

    private void putStub(String className, String method, String script) {
        client.put().uri(STUB, className, method).contentType(MediaType.APPLICATION_JSON)
                .body(Map.of("script", script)).retrieve().toBodilessEntity();
    }

    private int recordCount() {
        return get("/sidedoor/v1/records").get("records").size();
    }

    @Test
    void 一覧には顧客と操作する人と在庫と注文が並ぶ() {
        JsonNode initial = get("/api/shop");
        assertThat(initial.get("customers").valueStream().map(c -> c.get("id").stringValue()))
                .containsExactly("C001", "C002");
        assertThat(initial.get("staff").valueStream().map(s -> s.get("id").stringValue()))
                .containsExactly("S001", "S002");
        assertThat(initial.get("staff").get(0).get("name").stringValue()).isEqualTo("佐藤 一郎");
        assertThat(initial.get("stocks").valueStream().map(s -> s.get("productCode").stringValue()))
                .containsExactly("P001", "P002");
        assertThat(initial.get("stocks").get(0).get("name").stringValue()).isEqualTo("万年筆");
        assertThat(initial.get("stocks").get(1).get("quantity").asInt()).isEqualTo(100);
        assertThat(initial.get("orders")).isEmpty();

        assertThat(place("L-1")).isEqualTo(201);
        JsonNode after = get("/api/shop");
        assertThat(after.get("orders")).hasSize(1);
        assertThat(after.get("orders").get(0).get("orderNo").stringValue()).isEqualTo("L-1");
        assertThat(after.get("orders").get(0).get("status").stringValue()).isEqualTo("ACCEPTED");
        assertThat(after.get("stocks").get(0).get("quantity").asInt()).isZero();
    }

    @Test
    void 一覧と初期化は記録に残らない() {
        record(true);
        get("/api/shop");
        client.post().uri("/api/shop/reset").retrieve().toBodilessEntity();
        assertThat(place("R-1")).isEqualTo(201);
        get("/api/shop");
        client.post().uri("/api/shop/reset").retrieve().toBodilessEntity();

        // 記録は非同期に残るので、注文の1件になるのを待ち、その後も増えないことを確かめる。
        await().untilAsserted(() -> assertThat(recordCount()).isEqualTo(1));
        await().during(Duration.ofMillis(300)).untilAsserted(() -> assertThat(recordCount()).isEqualTo(1));
    }

    @Test
    void スタブを登録したままでも一覧は本物の状態を返し初期化は本物の状態へ戻す() {
        assertThat(place("S-1")).isEqualTo(201);
        // 横取り点で何を返させても、一覧と初期化には効かない。
        putStub(PACKAGE + "repository.StockRepository", "findByProductCode", "null");
        putStub(PACKAGE + "repository.OrderRepository", "findByOrderNo", "null");
        putStub(PACKAGE + "repository.OrderRepository", "insert", "null");
        putStub(PACKAGE + "repository.CustomerRepository", "findById", "null");

        JsonNode shop = get("/api/shop");
        assertThat(shop.get("orders")).hasSize(1);
        assertThat(shop.get("stocks").get(0).get("quantity").asInt()).isZero();
        assertThat(shop.get("customers")).hasSize(2);
        assertThat(shop.get("staff")).hasSize(2);

        JsonNode reset = mapper.readTree(client.post().uri("/api/shop/reset").retrieve().body(String.class));
        assertThat(reset.get("orders")).isEmpty();
        assertThat(reset.get("stocks").get(0).get("quantity").asInt()).isEqualTo(1);
        assertThat(get("/api/shop").get("orders")).isEmpty();
        // sidedoor のスタブは消えない。
        assertThat(get("/sidedoor/v1/stubs").get("stubs")).hasSize(4);
    }

    @Test
    void 初期化の後に同じ注文番号でまた注文と出荷ができる() {
        assertThat(place("N-1")).isEqualTo(201);
        assertThat(ship("N-1")).isEqualTo(201);
        assertThat(place("N-1")).isEqualTo(409);
        assertThat(ship("N-1")).isEqualTo(409);

        client.post().uri("/api/shop/reset").retrieve().toBodilessEntity();

        assertThat(place("N-1")).isEqualTo(201);
        assertThat(ship("N-1")).isEqualTo(201);
        JsonNode orders = get("/api/shop").get("orders");
        assertThat(orders).hasSize(1);
        assertThat(orders.get(0).get("status").stringValue()).isEqualTo("SHIPPED");
        assertThat(orders.get(0).get("trackingNo").stringValue()).isEqualTo("TRK-N-1");
    }

    @Test
    void 初期化は初期データにない行を消す() {
        jdbc.sql("insert into stock (product_code, name, unit_price, quantity) values ('Z9', '余分', 1.00, 5)")
                .update();
        assertThat(get("/api/shop").get("stocks")).hasSize(3);
        client.post().uri("/api/shop/reset").retrieve().toBodilessEntity();
        assertThat(get("/api/shop").get("stocks")).hasSize(2);
    }

    @Test
    void 画面が返る() {
        String html = client.get().uri("/").retrieve().body(String.class);
        assertThat(html).contains("<title>注文と出荷", "shop.js", "shop.css");
        assertThat(client.get().uri("/shop.js").retrieve().body(String.class)).contains("/api/shop");
        assertThat(client.get().uri("/shop.css").retrieve().body(String.class)).contains("prefers-color-scheme");
    }
}
