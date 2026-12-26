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

import java.util.Objects;

import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import cherry.sidedoor.demo.shop.external.PaymentGateway;
import cherry.sidedoor.demo.shop.repository.Order;
import cherry.sidedoor.demo.shop.repository.OrderRepository;
import cherry.sidedoor.demo.shop.repository.OrderStatus;
import cherry.sidedoor.demo.shop.repository.StockRepository;

/**
 * 注文の取消しの業務。
 *
 * <p>{@code @Transactional} は使わず、更新の部分だけを {@link TransactionTemplate} でトランザクションにする。
 * 返金と通知のような外部への作用は、更新を確定した後に行う。
 */
@Service
public class CancellationService {

    private final TransactionTemplate transaction;

    private final OrderRepository orderRepository;

    private final StockRepository stockRepository;

    private final PaymentGateway paymentGateway;

    private final CustomerService customerService;

    private final NotificationService notificationService;

    public CancellationService(PlatformTransactionManager transactionManager, OrderRepository orderRepository,
            StockRepository stockRepository, PaymentGateway paymentGateway, CustomerService customerService,
            NotificationService notificationService) {
        this.transaction = new TransactionTemplate(transactionManager);
        this.orderRepository = orderRepository;
        this.stockRepository = stockRepository;
        this.paymentGateway = paymentGateway;
        this.customerService = customerService;
        this.notificationService = notificationService;
    }

    /**
     * 注文を取り消す。
     *
     * @throws AlreadyCancelledException 取消し済みのとき
     * @throws AlreadyShippedException 出荷済みのとき
     */
    public Order cancel(String orderNo) {
        Order cancelled = Objects.requireNonNull(transaction.execute(status -> {
            Order order = orderRepository.findByOrderNo(orderNo)
                    .orElseThrow(() -> new NotFoundException("注文が見つかりません: " + orderNo));
            if (order.status() == OrderStatus.CANCELLED) {
                throw new AlreadyCancelledException(orderNo);
            }
            if (order.status() == OrderStatus.SHIPPED) {
                throw new AlreadyShippedException(orderNo);
            }
            stockRepository.increase(order.productCode(), order.quantity());
            orderRepository.markCancelled(orderNo);
            return order.cancelled();
        }));
        paymentGateway.refund(orderNo);
        notificationService.notify(customerService.require(cancelled.customerId()),
                "ご注文を取り消しました: " + orderNo);
        return cancelled;
    }
}
