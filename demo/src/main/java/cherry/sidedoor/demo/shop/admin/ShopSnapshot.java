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

package cherry.sidedoor.demo.shop.admin;

import java.util.List;

import cherry.sidedoor.demo.shop.repository.Customer;
import cherry.sidedoor.demo.shop.repository.Order;
import cherry.sidedoor.demo.shop.repository.Review;
import cherry.sidedoor.demo.shop.repository.Staff;
import cherry.sidedoor.demo.shop.repository.Stock;

/**
 * 顧客・操作する人・在庫・注文・評価の一覧。
 *
 * @param customers 顧客(顧客 ID の順)
 * @param staff 操作する人(担当者 ID の順)
 * @param stocks 商品と在庫(商品コードの順)
 * @param orders 注文(新しい順)
 * @param reviews 評価(顧客 ID、商品コードの順)
 */
public record ShopSnapshot(List<Customer> customers, List<Staff> staff, List<Stock> stocks, List<Order> orders,
        List<Review> reviews) {
}
