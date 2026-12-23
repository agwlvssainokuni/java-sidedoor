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

import static org.assertj.core.api.Assertions.assertThat;

import java.io.File;
import java.io.IOException;
import java.net.URL;
import java.net.URLClassLoader;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.core.io.DefaultResourceLoader;

import cherry.sidedoor.integration.ApiClient.Response;
import cherry.sidedoor.integration.app.IntegrationApplication;
import cherry.sidedoor.integration.app.domain.CustomerRepository;
import cherry.sidedoor.integration.app.domain.ProductRepository;
import cherry.sidedoor.integration.app.domain.PurchaseOrderRepository;
import cherry.sidedoor.integration.app.service.OrderService;
import tools.jackson.databind.JsonNode;

/** 関連を持つエンティティを結果として返す。 */
class EntityResultTest extends AppTest {

    /** 値は表示できなくても、呼出しは成立し、原因が分かる。 */
    private static void assertLazyInitializationException(Response response, String association) {
        assertThat(response.status()).isEqualTo(200);
        assertThat(response.text("/outcome")).isEqualTo("RETURNED");
        assertThat(response.json().get("value").isNull()).isTrue();
        assertThat(response.text("/serializationError/message")).contains("no session", association);
        assertThat(response.text("/serializationError/cause/type"))
                .isEqualTo("org.hibernate.LazyInitializationException");
    }

    @Test
    void 読み込んでいない関連があれば原因を返す() {
        assertLazyInitializationException(client.invoke(CustomerRepository.class, "findByName", "['alice']"),
                "Customer[\"orders\"]");
        assertLazyInitializationException(client.invoke(PurchaseOrderRepository.class, "findAll()", null),
                "PurchaseOrder[\"customer\"]");
    }

    @Test
    void 初期化していないプロキシでも原因を返す() {
        long id = customers.findByName("alice").orElseThrow().getId();
        Response response = client.invoke(CustomerRepository.class, "getReferenceById", "[" + id + "]");
        assertLazyInitializationException(response, "Customer");
        assertThat(response.text("/type")).contains("HibernateProxy");
    }

    @Test
    void 循環した関連でもすぐに原因を返す() {
        Response response = client.invoke(CustomerRepository.class, "findWithOrdersByName", "['alice']");
        assertThat(response.text("/outcome")).isEqualTo("RETURNED");
        assertThat(response.json().get("value").isNull()).isTrue();
        assertThat(response.text("/serializationError/message")).contains("nesting depth",
                "Customer[\"orders\"]->", "PurchaseOrder[\"customer\"]->");
        assertThat(response.body()).hasSizeLessThan(500_000);
    }

    @Test
    void 必要な項目だけを移した値は表示できる() {
        Response response = client.invoke(OrderService.class, "list", "['alice']");
        assertThat(response.json().at("/value/0/customer").stringValue()).isEqualTo("alice");
    }

    /** 文書に示した、エンティティのまま表示する方法。読み込んでいない関連は null になる。 */
    @Test
    void JacksonのHibernateモジュールを加えると表示できる() throws IOException {
        URL module = new File(System.getProperty("integration.hibernate-module")).toURI().toURL();
        try (URLClassLoader classLoader = new URLClassLoader(new URL[] { module }, getClass().getClassLoader());
                ConfigurableApplicationContext context = new SpringApplicationBuilder(IntegrationApplication.class)
                        .resourceLoader(new DefaultResourceLoader(classLoader)).run("--server.port=0")) {
            ApiClient other = new ApiClient(context.getEnvironment().getRequiredProperty("local.server.port", int.class));
            other.invoke(ProductRepository.class, "save", "[{code: 'A1', price: 1}]");
            other.invoke(OrderService.class, "place", "['alice', [{productCode: 'A1', quantity: 5}]]");

            JsonNode customer = other.invoke(CustomerRepository.class, "findByName", "['alice']").json();
            assertThat(customer.at("/value/name").stringValue()).isEqualTo("alice");
            assertThat(customer.at("/value/orders").isNull()).isTrue();
            JsonNode order = other.invoke(PurchaseOrderRepository.class, "findAll()", null).json();
            assertThat(order.at("/value/0/quantity").intValue()).isEqualTo(5);
            assertThat(order.at("/value/0/customer").isNull()).isTrue();
            assertThat(List.of(customer, order)).noneMatch(each -> each.has("serializationError"));

            // @Transient の項目は、結果には出なくなるが、引数に書いた値はそのまま渡る。
            String literal = "[{code: 'B1', memo: 'note'}]";
            assertThat(client.invoke(ProductRepository.class, "save", literal).text("/value/memo")).isEqualTo("note");
            assertThat(other.invoke(ProductRepository.class, "save", literal).json().get("value").has("memo")).isFalse();
            other.putStub(ProductRepository.class, "save", "({name: arg0.getMemo()})");
            assertThat(other.invoke(ProductRepository.class, "save", literal).text("/value/name")).isEqualTo("note");
        }
    }
}
