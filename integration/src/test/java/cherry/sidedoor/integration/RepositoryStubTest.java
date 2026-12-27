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
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;

import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;

import org.hibernate.Hibernate;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.aop.aspectj.AspectJExpressionPointcut;
import org.springframework.aop.support.AopUtils;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.transaction.support.TransactionTemplate;

import cherry.sidedoor.integration.app.domain.Customer;
import cherry.sidedoor.integration.app.domain.CustomerRepository;
import cherry.sidedoor.integration.app.domain.Product;
import cherry.sidedoor.integration.app.domain.ProductRepository;
import cherry.sidedoor.integration.app.domain.PurchaseOrderRepository;
import cherry.sidedoor.integration.app.service.OrderService;
import cherry.sidedoor.integration.app.service.OrderService.Line;
import cherry.sidedoor.integration.app.web.CustomerController;
import cherry.sidedoor.stub.StubExecutionException;

/** Spring Data JPA のリポジトリのメソッドをスタブで差し替える。 */
class RepositoryStubTest extends AppTest {

    private static final String OPTIONAL = "Java.type('java.util.Optional')";

    private void stub(Class<?> type, String method, String script) {
        assertThat(client.putStub(type, method, script).status()).isEqualTo(200);
    }

    @Test
    void Optionalのエンティティを返す() {
        stub(ProductRepository.class, "findByCode", "({code: arg0, name: 'stub', price: '9.90'})");
        Product product = products.findByCode("Z9").orElseThrow();
        assertThat(product.getCode()).isEqualTo("Z9");
        assertThat(product.getPrice()).isEqualByComparingTo("9.90");

        // 継承した、総称型のメソッド。
        stub(ProductRepository.class, "findById(Object)", "({id: arg0, name: 'stub'})");
        assertThat(products.findById(5L)).get().extracting(Product::getId, Product::getName).containsExactly(5L, "stub");
    }

    /** 実際の型で登録しても、キーも応答の method も消去した型の表記になるので、どちらの指定でも取得・解除できる。 */
    @Test
    void 総称型のメソッドを実際の型で登録する() {
        long apple = products.require("A1").getId();
        ApiClient.Response put = client.putStub(ProductRepository.class, "findById(Long)", "({id: arg0, name: 'stub'})");
        assertThat(put.status()).isEqualTo(200);
        assertThat(put.text("/method")).isEqualTo("findById(java.lang.Object)");
        assertThat(products.findById(5L)).get().extracting(Product::getName).isEqualTo("stub");

        for (String method : List.of("findById(Object)", "findById", "findById(Long)")) {
            ApiClient.Response get = client.get(ApiClient.query("/sidedoor/v1/stub", "className",
                    ProductRepository.class.getName(), "method", method));
            assertThat(get.status()).as(method).isEqualTo(200);
            assertThat(get.text("/method")).isEqualTo("findById(java.lang.Object)");
        }

        ApiClient.Response delete = client.send("DELETE", ApiClient.query("/sidedoor/v1/stub", "className",
                ProductRepository.class.getName(), "method", "findById(Object)"), null);
        assertThat(delete.json().get("removed").intValue()).isEqualTo(1);
        assertThat(products.findById(apple)).get().extracting(Product::getName).isEqualTo("apple");
    }

    /** Optional を返すメソッドでは、null も、空の Optional になる。 */
    @Test
    void 該当なしは空のOptionalで表す() {
        stub(ProductRepository.class, "findByCode", OPTIONAL + ".empty()");
        assertThat(products.findByCode("A1")).isEmpty();
        stub(ProductRepository.class, "findByCode", "null");
        assertThat(products.findByCode("A1")).isEmpty();
    }

    @Test
    void エンティティの一覧を返す() {
        stub(ProductRepository.class, "findByNameContainingOrderByCode",
                "[{code: arg0}, new (Java.type('" + Product.class.getName() + "'))('N', 'new', null)]");
        assertThat(products.findByNameContainingOrderByCode("x")).hasOnlyElementsOfType(Product.class)
                .extracting(Product::getCode).containsExactly("x", "N");
        stub(ProductRepository.class, "findAll()", "[]");
        assertThat(products.findAll()).isEmpty();
    }

    @Test
    void エンティティを1件返す() {
        stub(ProductRepository.class, "require", "({code: arg0})");
        assertThat(products.require("Z9").getCode()).isEqualTo("Z9");
        stub(ProductRepository.class, "save", "arg0");
        Product unsaved = new Product("C1", "cherry", BigDecimal.ONE);
        assertThat(products.save(unsaved)).isSameAs(unsaved);
        assertThat(products.count()).isEqualTo(3);
    }

    @Test
    void voidのメソッドを何もしないものに差し替える() {
        stub(ProductRepository.class, "delete", "undefined");
        products.delete(products.require("B1"));
        assertThat(products.count()).isEqualTo(3);
    }

    @Test
    void 例外を起こすと呼出し元のトランザクションが取り消される() {
        stub(OrderService.class, "list", "[]");
        stub(PurchaseOrderRepository.class, "save", """
                throw new (Java.type('org.springframework.dao.DataIntegrityViolationException'))('stub')
                """);
        String body = client.invoke(OrderService.class, "place", "['bob', [{productCode: 'A1', quantity: 1}]]").body();
        assertThat(body).contains("THREW", DataIntegrityViolationException.class.getName());
        assertThat(customers.findByName("bob")).isEmpty();
    }

    /** Page の件数なども失われず、エンティティの読み込んでいない関連も読み込まない。 */
    @Test
    void 元の処理の戻り値をそのまま返す(@Autowired TransactionTemplate transaction) {
        stub(ProductRepository.class, "findAll(Pageable)", "const result = proceed(); result");
        PageRequest request = PageRequest.of(1, 2, Sort.by("code"));
        Page<Product> page = products.findAll(request);
        assertThat(page.getContent()).extracting(Product::getCode).containsExactly("B1");
        assertThat(page.getTotalElements()).isEqualTo(3);
        assertThat(page.getPageable()).isEqualTo(request);

        transaction.executeWithoutResult(status -> {
            Customer alice = customers.findByName("alice").orElseThrow();
            stub(CustomerRepository.class, "findByName", "const result = proceed(); result");
            assertThat(customers.findByName("alice")).containsSame(alice);
            assertThat(Hibernate.isInitialized(alice.getOrders())).isFalse();
        });
    }

    @Test
    void エンティティの一部だけを変えて返す() {
        stub(ProductRepository.class, "require", "copy(proceed(), {price: 0})");
        Product product = products.require("A1");
        assertThat(product.getCode()).isEqualTo("A1");
        assertThat(product.getName()).isEqualTo("apple");
        assertThat(product.getId()).isNotNull();
        assertThat(product.getPrice()).isEqualByComparingTo("0");

        client.clearStubs();
        assertThat(products.require("A1").getPrice()).isEqualByComparingTo("1.50");
    }

    @Test
    void OptionalやPageやListの中のエンティティを写す() {
        stub(ProductRepository.class, "findByCode", "proceed().map(each => copy(each, {price: 0}))");
        assertThat(products.findByCode("A1").orElseThrow().getPrice()).isEqualByComparingTo("0");
        assertThat(products.findByCode("none")).isEmpty();

        stub(ProductRepository.class, "findAll(Pageable)", "proceed().map(each => copy(each, {price: 0}))");
        Page<Product> page = products.findAll(PageRequest.of(0, 2, Sort.by("code")));
        assertThat(page).allSatisfy(product -> assertThat(product.getPrice()).isEqualByComparingTo("0")).hasSize(2);
        assertThat(page.getTotalElements()).isEqualTo(3);

        stub(ProductRepository.class, "findByNameContainingOrderByCode",
                "Array.from(proceed()).map(each => copy(each, {price: 0}))");
        assertThat(products.findByNameContainingOrderByCode("a"))
                .allSatisfy(product -> assertThat(product.getPrice()).isEqualByComparingTo("0"))
                .extracting(Product::getCode).containsExactly("A1", "A2", "B1");
    }

    /** 写したものはデータベースとつながっていないので、アプリが save を呼ばなければ保存されない。 */
    @Test
    void トランザクションの中で写しても元のエンティティの変更にならない(@Autowired TransactionTemplate transaction) {
        stub(ProductRepository.class, "findByCode", "proceed().map(each => copy(each, {price: 0}))");
        transaction.executeWithoutResult(status -> {
            Product copied = products.findByCode("A1").orElseThrow();
            assertThat(copied.getPrice()).isEqualByComparingTo("0");
        });
        client.clearStubs();
        assertThat(products.require("A1").getPrice()).isEqualByComparingTo("1.50");

        stub(CustomerRepository.class, "findByName", "proceed().map(each => copy(each, {name: 'copy'}))");
        transaction.executeWithoutResult(status -> {
            Customer copied = customers.findByName("alice").orElseThrow();
            assertThat(copied.getName()).isEqualTo("copy");
            assertThat(Hibernate.isInitialized(copied.getOrders())).isFalse();
        });
        client.clearStubs();
        assertThat(customers.findByName("alice")).get().extracting(Customer::getName).isEqualTo("alice");
    }

    @Test
    void 写したエンティティをアプリが保存すると変えた値も保存される(@Autowired TransactionTemplate transaction) {
        stub(ProductRepository.class, "findByCode", "proceed().map(each => copy(each, {price: 0}))");
        transaction.executeWithoutResult(status -> products.save(products.findByCode("A1").orElseThrow()));
        client.clearStubs();
        assertThat(products.require("A1").getPrice()).isEqualByComparingTo("0");
    }

    @Test
    void 初期化していないプロキシはunproxyしてから写す(@Autowired TransactionTemplate transaction) {
        long id = products.require("A1").getId();
        stub(ProductRepository.class, "getReferenceById", "copy(proceed(), {price: 0})");
        transaction.executeWithoutResult(status -> assertThatExceptionOfType(StubExecutionException.class)
                .isThrownBy(() -> products.getReferenceById(id))
                .withMessageContaining("Java.type(\"org.hibernate.Hibernate\").unproxy(値)"));

        stub(ProductRepository.class, "getReferenceById",
                "copy(Java.type(\"org.hibernate.Hibernate\").unproxy(proceed()), {price: 0})");
        transaction.executeWithoutResult(status -> {
            Product copied = products.getReferenceById(id);
            assertThat(copied.getName()).isEqualTo("apple");
            assertThat(copied.getPrice()).isEqualByComparingTo("0");
        });
    }

    /** default メソッドの本体は、スタブのアスペクトより内側のプロキシのメソッドを呼ぶ。 */
    @Test
    void リポジトリの中からの呼出しには効かない() {
        stub(ProductRepository.class, "findByCode", OPTIONAL + ".empty()");
        assertThat(products.require("A1").getName()).isEqualTo("apple");
    }

    @Test
    void サービスからの呼出しに効く(@Autowired OrderService service) {
        stub(ProductRepository.class, "require", "throw new (Java.type('java.lang.IllegalStateException'))('在庫なし')");
        assertThatExceptionOfType(IllegalStateException.class)
                .isThrownBy(() -> service.place("alice", List.of(new Line("A1", 1)))).withMessage("在庫なし");
    }

    /** 継承したメソッド、派生クエリ、default メソッドのすべてに当たること。 */
    @ParameterizedTest
    @ValueSource(strings = {
            "execution(* cherry.sidedoor.integration.app.domain..*(..))",
            "execution(* cherry.sidedoor.integration.app.domain.ProductRepository.*(..))",
            "execution(* org.springframework.data.repository.Repository+.*(..))" })
    void リポジトリに当たるポイントカット(String expression) throws NoSuchMethodException {
        assertThat(matches(expression, "findById", Object.class)).isTrue();
        assertThat(matches(expression, "findByCode", String.class)).isTrue();
        assertThat(matches(expression, "require", String.class)).isTrue();
    }

    @Test
    void 効くスタブには効かない見込みと知らせない() {
        for (String method : List.of("findByCode", "findById(Object)", "save", "findAll(Pageable)", "require")) {
            assertThat(client.putStub(ProductRepository.class, method, "null").json().has("ineffective")).as(method)
                    .isFalse();
        }
        assertThat(client.putStub(OrderService.class, "place", "null").json().has("ineffective")).isFalse();
        assertThat(client.putStub(CustomerController.class, "register", "null").text("/ineffective"))
                .contains("アスペクトの範囲に入っていません");
        assertThat(client.putStub(Customer.class, "getName", "null").text("/ineffective"))
                .contains("このクラスの Bean が見つかりません");
    }

    /** within は実装のクラス(Spring Data の SimpleJpaRepository やプロキシ)で判定される。 */
    @Test
    void withinはリポジトリに当たらない() throws NoSuchMethodException {
        assertThat(matches("within(cherry.sidedoor.integration.app.domain..*)", "findByCode", String.class)).isFalse();
    }

    private boolean matches(String expression, String method, Class<?>... parameterTypes)
            throws NoSuchMethodException {
        AspectJExpressionPointcut pointcut = new AspectJExpressionPointcut();
        pointcut.setExpression(expression);
        Class<?> proxy = products.getClass();
        return AopUtils.canApply(pointcut, proxy)
                && pointcut.matches(ProductRepository.class.getMethod(method, parameterTypes), proxy);
    }

    @Test
    void 登録を解除すると元に戻る() {
        stub(ProductRepository.class, "count()", "99");
        assertThat(products.count()).isEqualTo(99);
        client.clearStubs();
        assertThat(products.count()).isEqualTo(3);
        assertThat(Optional.of(products.require("A1").getName())).contains("apple");
    }
}
