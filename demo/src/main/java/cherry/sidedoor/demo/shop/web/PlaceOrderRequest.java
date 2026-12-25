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

/**
 * 注文の要求。
 *
 * @param orderNo 注文番号
 * @param customerId 顧客 ID
 * @param productCode 商品コード
 * @param quantity 数量
 */
public record PlaceOrderRequest(String orderNo, String customerId, String productCode, int quantity) {
}
