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

import java.util.List;

import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.data.repository.CrudRepository;

import cherry.sidedoor.integration.ApiClient.Response;
import cherry.sidedoor.integration.app.domain.Customer;
import cherry.sidedoor.integration.app.domain.CustomerRepository;
import cherry.sidedoor.integration.app.domain.Product;
import cherry.sidedoor.integration.app.domain.ProductRepository;
import cherry.sidedoor.integration.app.domain.PurchaseOrder;
import cherry.sidedoor.integration.app.domain.PurchaseOrderRepository;
import cherry.sidedoor.integration.app.service.OrderService;
import tools.jackson.databind.JsonNode;

/** Spring Data JPA のリポジトリを、インタフェースの名前を指定して呼び出す。 */
class RepositoryInvocationTest extends AppTest {

    private JsonNode returned(Class<?> type, String method, String script) {
        Response response = client.invoke(type, method, script);
        assertThat(response.text("/outcome")).as(response.body()).isEqualTo("RETURNED");
        assertThat(response.json().has("serializationError")).as(response.body()).isFalse();
        return response.json().get("value");
    }

    private static List<String> texts(JsonNode array, String name) {
        return array.valueStream().map(each -> each.get(name).stringValue()).toList();
    }

    @Test
    void オブジェクトリテラルからエンティティを作って保存する() {
        JsonNode saved = returned(ProductRepository.class, "save", "[{code: 'C1', name: 'cherry', price: '3.10'}]");
        Product product = products.findById(saved.get("id").longValue()).orElseThrow();
        assertThat(product.getCode()).isEqualTo("C1");
        assertThat(product.getPrice()).isEqualByComparingTo("3.10");

        returned(ProductRepository.class, "saveAll", "[[{code: 'C2', name: 'x'}, {code: 'C3', name: 'y'}]]");
        assertThat(products.findByCode("C3")).isPresent();
    }

    /** 主キーのあるオブジェクトを保存すると、更新になる。 */
    @Test
    void 主キーを付けて保存すると更新になる() {
        long id = products.require("A1").getId();
        returned(ProductRepository.class, "save", "[{id: %d, code: 'A1', name: 'updated', price: 9}]".formatted(id));
        assertThat(products.require("A1").getName()).isEqualTo("updated");
        assertThat(products.count()).isEqualTo(3);
    }

    @Test
    void 主キーで探す() {
        long id = products.require("A1").getId();
        assertThat(returned(ProductRepository.class, "findById", "[" + id + "]").get("name").stringValue())
                .isEqualTo("apple");
        assertThat(returned(ProductRepository.class, "findById", "[-1]").isNull()).isTrue();
        assertThat(returned(ProductRepository.class, "findAllById", "[[" + id + ", -1]]")).hasSize(1);
        assertThat(returned(ProductRepository.class, "existsById", "[" + id + "]").booleanValue()).isTrue();
    }

    @Test
    void 派生クエリとデフォルトメソッドを呼び出す() {
        assertThat(texts(returned(ProductRepository.class, "findByNameContainingOrderByCode", "['a']"), "code"))
                .containsExactly("A1", "A2", "B1");
        assertThat(returned(ProductRepository.class, "require", "['A2']").get("name").stringValue())
                .isEqualTo("avocado");
        assertThat(texts(returned(ProductRepository.class, "findNamesByCodeIn", "[['B1']]"), "name"))
                .containsExactly("banana");

        Response threw = client.invoke(ProductRepository.class, "require", "['Z9']");
        assertThat(threw.text("/outcome")).isEqualTo("THREW");
        assertThat(threw.text("/exception/type")).isEqualTo("java.util.NoSuchElementException");
    }

    @Test
    void ソートとページングの引数をJavaの型で作る() {
        String sort = "Java.type('org.springframework.data.domain.Sort').by('code').descending()";
        assertThat(texts(returned(ProductRepository.class, "findAll(Sort)", sort), "code"))
                .containsExactly("B1", "A2", "A1");

        JsonNode page = returned(ProductRepository.class, "findAll(Pageable)",
                "Java.type('org.springframework.data.domain.PageRequest').of(1, 2, " + sort + ")");
        assertThat(texts(page.get("content"), "code")).containsExactly("A1");
        assertThat(page.get("totalElements").intValue()).isEqualTo(3);
        assertThat(page.get("totalPages").intValue()).isEqualTo(2);
    }

    /** エンティティは遅延読込みの関連を持つので、JSON にして作り直そうとすると失敗する。 */
    @Test
    void 読み込んだエンティティを関連に入れて保存する() {
        String script = """
                const customer = appctx.getBean('customerRepository').findById(%d).get();
                const product = appctx.getBean('productRepository').getReferenceById(%d);
                [{customer, product, quantity: 7}]
                """.formatted(customers.findByName("alice").orElseThrow().getId(), products.require("B1").getId());
        Response response = client.invoke(PurchaseOrderRepository.class, "save", script);
        assertThat(response.text("/outcome")).as(response.body()).isEqualTo("RETURNED");
        List<PurchaseOrder> saved = orders.findByCustomerNameOrderById("alice");
        assertThat(saved).extracting(PurchaseOrder::getQuantity).containsExactly(3, 1, 7);
    }

    @Test
    void 引数を変換できなければエンティティの型の名前が分かる() {
        Response response = client.invoke(ProductRepository.class, "save", "[{cood: 'C1'}]");
        assertThat(response.status()).isEqualTo(422);
        assertThat(response.text("/message")).contains(Product.class.getName(), "cood");
    }

    @Test
    void 例外でトランザクションが取り消される() {
        Response threw = client.invoke(OrderService.class, "place",
                "['bob', [{productCode: 'A1', quantity: 1}, {productCode: 'Z9', quantity: 1}]]");
        assertThat(threw.text("/exception/type")).isEqualTo("java.util.NoSuchElementException");
        assertThat(customers.findByName("bob")).isEmpty();
        assertThat(orders.count()).isEqualTo(2);

        assertThat(returned(OrderService.class, "place", "['bob', [{productCode: 'A1', quantity: 1}]]").intValue())
                .isEqualTo(1);
        assertThat(customers.findByName("bob")).isPresent();
        assertThat(texts(returned(OrderService.class, "list", "['alice']"), "product"))
                .containsExactly("apple", "avocado");
    }

    /** 総称型の引数は、リポジトリの宣言した実際の型(主キーは Long、エンティティは Product)でも指定できる。 */
    @Test
    void 総称型の引数は実際の型でも指定できる() {
        String id = "[" + products.require("A1").getId() + "]";
        JsonNode found = returned(ProductRepository.class, "findById(Long)", id);
        assertThat(found.get("code").stringValue()).isEqualTo("A1");
        assertThat(returned(ProductRepository.class, "findById(java.lang.Long)", id)).isEqualTo(found);
        assertThat(returned(ProductRepository.class, "findById(Object)", id)).isEqualTo(found);

        JsonNode saved = returned(ProductRepository.class, "save(Product)",
                "[{code: 'C1', name: 'cherry', price: '3.10'}]");
        assertThat(products.findById(saved.get("id").longValue())).get().extracting(Product::getCode)
                .isEqualTo("C1");
        assertThat(returned(ProductRepository.class, "save(" + Product.class.getName() + ")",
                "[{code: 'C2', name: 'x'}]").get("code").stringValue()).isEqualTo("C2");

        // リポジトリの型引数と違う型では見つからない。
        assertThat(client.invoke(ProductRepository.class, "findById(String)", "[1]").text("/code"))
                .isEqualTo("METHOD_NOT_FOUND");
        // 指定したクラスだけで型変数を解決する。
        assertThat(client.invoke(CrudRepository.class, "findById(Long)", "[1]").text("/code"))
                .isEqualTo("METHOD_NOT_FOUND");
    }

    @Test
    void Beanの候補はリポジトリのインタフェースの名前になる() {
        Response response = client
                .get(ApiClient.query("/sidedoor/v1/beans", "className", CrudRepository.class.getName()));
        assertThat(texts(response.json().get("beans"), "className")).containsExactly(
                CustomerRepository.class.getName(), ProductRepository.class.getName(),
                PurchaseOrderRepository.class.getName());
        assertThat(texts(response.json().get("beans"), "beanName")).containsExactly("customerRepository",
                "productRepository", "purchaseOrderRepository");
    }

    /**
     * 一覧と正規の表記は消去した型のままなので、主キーもエンティティも Object になる。総称型の引数や戻り値がある候補には、
     * 実際の型を {@code actualMethod} と {@code actualReturnType} として添える。
     */
    @ParameterizedTest
    @CsvSource(delimiter = '|', nullValues = "-", textBlock = """
            findById   | findById(Object)   | java.util.Optional | findById(Long)   | Optional<Product>
            save       | save(Object)       | java.lang.Object   | save(Product)    | Product
            saveAll    | saveAll(Iterable)  | java.util.List     | -                | List<Product>
            deleteById | deleteById(Object) | void               | deleteById(Long) | -
            findByCode | findByCode(String) | java.util.Optional | -                | Optional<Product>
            require    | require(String)    | cherry.sidedoor.integration.app.domain.Product | - | -
            """)
    void メソッドの候補に継承したものも含まれる(String name, String shortMethod, String returnType,
            @Nullable String actualMethod, @Nullable String actualReturnType) {
        Response response = client.get(ApiClient.query("/sidedoor/v1/methods", "className",
                ProductRepository.class.getName(), "methodName", name));
        assertThat(texts(response.json().get("methods"), "shortMethod")).containsExactly(shortMethod);
        assertThat(texts(response.json().get("methods"), "returnType")).containsExactly(returnType);
        JsonNode method = response.json().get("methods").get(0);
        if (actualMethod == null) {
            assertThat(method.has("actualMethod")).isFalse();
        } else {
            assertThat(method.get("actualMethod").stringValue()).isEqualTo(actualMethod);
        }
        if (actualReturnType == null) {
            assertThat(method.has("actualReturnType")).isFalse();
        } else {
            assertThat(method.get("actualReturnType").stringValue()).isEqualTo(actualReturnType);
        }
    }

    @Test
    void オーバーロードされたfindAllは引数の型で選ぶ() {
        Response response = client.invoke(CustomerRepository.class, "findAll", null);
        assertThat(response.text("/code")).isEqualTo("METHOD_AMBIGUOUS");
        assertThat(response.json().get("candidates").valueStream().map(JsonNode::stringValue)).contains("findAll()",
                "findAll(org.springframework.data.domain.Sort)", "findAll(org.springframework.data.domain.Pageable)");
        assertThat(client.invoke(CustomerRepository.class, "findAll()", null).text("/outcome")).isEqualTo("RETURNED");
        assertThat(customers.findAll()).extracting(Customer::getName).containsExactly("alice");
    }
}
