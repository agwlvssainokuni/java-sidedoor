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

package cherry.sidedoor.demo.shop.service;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.time.ZoneId;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import cherry.sidedoor.demo.shop.external.PaymentReceipt;
import cherry.sidedoor.demo.shop.repository.Customer;
import cherry.sidedoor.demo.shop.repository.Order;
import cherry.sidedoor.demo.shop.repository.OrderRepository;
import cherry.sidedoor.demo.shop.repository.OrderStatus;
import cherry.sidedoor.demo.shop.repository.Stock;

/** 注文の業務。 */
@Service
public class OrderService {

    private final CustomerService customerService;

    private final StockService stockService;

    private final PaymentService paymentService;

    private final OrderRepository orderRepository;

    private final NotificationService notificationService;

    public OrderService(CustomerService customerService, StockService stockService, PaymentService paymentService,
            OrderRepository orderRepository, NotificationService notificationService) {
        this.customerService = customerService;
        this.stockService = stockService;
        this.paymentService = paymentService;
        this.orderRepository = orderRepository;
        this.notificationService = notificationService;
    }

    /** 顧客の確認、在庫の引当て、決済、注文の登録、通知の順に行う。 */
    @Transactional
    public Order place(String orderNo, String customerId, String productCode, int quantity) {
        Customer customer = customerService.require(customerId);
        Stock stock = stockService.reserve(productCode, quantity);
        BigDecimal amount = stock.unitPrice().multiply(BigDecimal.valueOf(quantity));
        PaymentReceipt receipt = paymentService.pay(orderNo, amount);
        Order order = new Order(orderNo, customer.id(), productCode, quantity, amount, OrderStatus.ACCEPTED,
                receipt.paymentNo(), null, LocalDateTime.now(ZoneId.systemDefault()));
        orderRepository.insert(order);
        notificationService.notify(customer, "ご注文を受け付けました: " + orderNo);
        return order;
    }

    public Order find(String orderNo) {
        return orderRepository.findByOrderNo(orderNo)
                .orElseThrow(() -> new NotFoundException("注文が見つかりません: " + orderNo));
    }
}
