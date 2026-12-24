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

package cherry.sidedoor.integration.app.service;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;

import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import cherry.sidedoor.integration.app.domain.Customer;
import cherry.sidedoor.integration.app.domain.CustomerRepository;
import cherry.sidedoor.integration.app.domain.Product;
import cherry.sidedoor.integration.app.domain.ProductRepository;
import cherry.sidedoor.integration.app.domain.PurchaseOrder;
import cherry.sidedoor.integration.app.domain.PurchaseOrderRepository;

@Service
@Transactional
public class OrderService {

    public record Line(String productCode, int quantity) {
    }

    public record OrderSummary(String customer, String product, BigDecimal amount) {

        static OrderSummary of(PurchaseOrder order) {
            Product product = order.getProduct();
            return new OrderSummary(order.getCustomer().getName(), product.getName(),
                    product.getPrice().multiply(BigDecimal.valueOf(order.getQuantity())));
        }
    }

    private final CustomerRepository customers;

    private final ProductRepository products;

    private final PurchaseOrderRepository orders;

    public OrderService(CustomerRepository customers, ProductRepository products, PurchaseOrderRepository orders) {
        this.customers = customers;
        this.products = products;
        this.orders = orders;
    }

    /** 顧客がいなければ作り、注文を1件ずつ保存する。途中で失敗すれば、すべて取り消す。 */
    public int place(String customerName, List<Line> lines) {
        Customer customer = customers.findByName(customerName)
                .orElseGet(() -> customers.save(new Customer(customerName, LocalDate.now(ZoneId.systemDefault()))));
        for (Line line : lines) {
            orders.save(new PurchaseOrder(customer, products.require(line.productCode()), line.quantity()));
        }
        return lines.size();
    }

    /** 最初の注文だけを受け付ける。注文を持つ顧客なら失敗する。 */
    public int placeFirst(String customerName, List<Line> lines) {
        if (!orders.findByCustomerNameOrderById(customerName).isEmpty()) {
            throw new IllegalStateException("注文済みです: " + customerName);
        }
        return place(customerName, lines);
    }

    @Transactional(readOnly = true)
    public List<OrderSummary> list(String customerName) {
        return orders.findByCustomerNameOrderById(customerName).stream().map(OrderSummary::of).toList();
    }

    @PreAuthorize("hasRole('ADMIN')")
    public long cancelAll() {
        long count = orders.count();
        orders.deleteAllInBatch();
        return count;
    }
}
