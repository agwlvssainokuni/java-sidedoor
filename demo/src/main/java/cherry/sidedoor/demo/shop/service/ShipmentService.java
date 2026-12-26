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

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import cherry.sidedoor.demo.shop.external.Booking;
import cherry.sidedoor.demo.shop.external.CarrierClient;
import cherry.sidedoor.demo.shop.repository.Customer;
import cherry.sidedoor.demo.shop.repository.Order;
import cherry.sidedoor.demo.shop.repository.OrderRepository;
import cherry.sidedoor.demo.shop.repository.OrderStatus;

/** 出荷の業務。 */
@Service
public class ShipmentService {

    private final OrderRepository orderRepository;

    private final CustomerService customerService;

    private final CarrierClient carrierClient;

    private final NotificationService notificationService;

    public ShipmentService(OrderRepository orderRepository, CustomerService customerService,
            CarrierClient carrierClient, NotificationService notificationService) {
        this.orderRepository = orderRepository;
        this.customerService = customerService;
        this.carrierClient = carrierClient;
        this.notificationService = notificationService;
    }

    /**
     * 注文を出荷する。
     *
     * @throws AlreadyShippedException 出荷済みのとき
     * @throws AlreadyCancelledException 取消し済みのとき
     */
    @Transactional
    public Order ship(String orderNo) {
        Order order = orderRepository.findByOrderNo(orderNo)
                .orElseThrow(() -> new NotFoundException("注文が見つかりません: " + orderNo));
        if (order.status() == OrderStatus.SHIPPED) {
            throw new AlreadyShippedException(orderNo);
        }
        if (order.status() == OrderStatus.CANCELLED) {
            throw new AlreadyCancelledException(orderNo);
        }
        Customer customer = customerService.require(order.customerId());
        Booking booking = carrierClient.book(orderNo, customer.address());
        orderRepository.markShipped(orderNo, booking.trackingNo());
        notificationService.notify(customer, "商品を発送しました: " + orderNo);
        return order.shipped(booking.trackingNo());
    }
}
