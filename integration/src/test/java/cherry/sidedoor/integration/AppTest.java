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

import java.math.BigDecimal;
import java.time.LocalDate;

import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.boot.test.web.server.LocalServerPort;

import cherry.sidedoor.integration.app.IntegrationApplication;
import cherry.sidedoor.integration.app.domain.Customer;
import cherry.sidedoor.integration.app.domain.CustomerRepository;
import cherry.sidedoor.integration.app.domain.Product;
import cherry.sidedoor.integration.app.domain.ProductRepository;
import cherry.sidedoor.integration.app.domain.PurchaseOrder;
import cherry.sidedoor.integration.app.domain.PurchaseOrderRepository;
import cherry.sidedoor.stub.StubRegistry;

/** 対象アプリを同じ JVM の中で動かすテストの土台。同じ構成なら ApplicationContext を使い回す。 */
@SpringBootTest(classes = IntegrationApplication.class, webEnvironment = WebEnvironment.RANDOM_PORT)
abstract class AppTest {

    @Autowired
    CustomerRepository customers;

    @Autowired
    ProductRepository products;

    @Autowired
    PurchaseOrderRepository orders;

    ApiClient client;

    /** 商品(A1、A2、B1)と、注文を2件持つ顧客(alice)のある状態から始める。 */
    @BeforeEach
    void setUp(@LocalServerPort int port, @Autowired StubRegistry stubs) {
        client = new ApiClient(port, "X-Sidedoor-Api-Key", "secret");
        stubs.clear(null);
        orders.deleteAll();
        customers.deleteAll();
        products.deleteAll();
        Product apple = products.save(new Product("A1", "apple", new BigDecimal("1.50")));
        Product avocado = products.save(new Product("A2", "avocado", new BigDecimal("2.00")));
        products.save(new Product("B1", "banana", new BigDecimal("0.80")));
        Customer alice = customers.save(new Customer("alice", LocalDate.of(2026, 1, 2)));
        orders.save(new PurchaseOrder(alice, apple, 3));
        orders.save(new PurchaseOrder(alice, avocado, 1));
    }
}
