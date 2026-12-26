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

package cherry.sidedoor.demo.shop.web;

import jakarta.validation.Valid;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import cherry.sidedoor.demo.shop.repository.Order;
import cherry.sidedoor.demo.shop.service.CancellationService;
import cherry.sidedoor.demo.shop.service.OrderService;

/** 注文の API。 */
@RestController
@RequestMapping("/api/orders")
public class OrderController {

    private final OrderService orderService;

    private final CancellationService cancellationService;

    public OrderController(OrderService orderService, CancellationService cancellationService) {
        this.orderService = orderService;
        this.cancellationService = cancellationService;
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public Order place(@Valid @RequestBody PlaceOrderRequest request) {
        return orderService.place(request.orderNo(), request.customerId(), request.productCode(), request.quantity());
    }

    @PostMapping("/{orderNo}/cancellation")
    public Order cancel(@PathVariable String orderNo) {
        return cancellationService.cancel(orderNo);
    }

    @GetMapping("/{orderNo}")
    public Order find(@PathVariable String orderNo) {
        return orderService.find(orderNo);
    }
}
