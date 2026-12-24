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

package cherry.sidedoor.integration.app.web;

import java.util.List;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import cherry.sidedoor.integration.app.service.OrderService;
import cherry.sidedoor.integration.app.service.OrderService.Line;
import cherry.sidedoor.integration.app.service.OrderService.OrderSummary;

@RestController
@RequestMapping("/api/customers/{name}/orders")
public class OrderController {

    private final OrderService orderService;

    public OrderController(OrderService orderService) {
        this.orderService = orderService;
    }

    @GetMapping
    public List<OrderSummary> list(@PathVariable String name) {
        return orderService.list(name);
    }

    @PostMapping
    public int place(@PathVariable String name, @RequestBody List<Line> lines) {
        return orderService.place(name, lines);
    }

    @PostMapping("/first")
    public int placeFirst(@PathVariable String name, @RequestBody List<Line> lines) {
        return orderService.placeFirst(name, lines);
    }
}
