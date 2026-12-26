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

package cherry.sidedoor.demo.shop.repository;

import java.math.BigDecimal;
import java.time.LocalDateTime;

import org.jspecify.annotations.Nullable;

/**
 * 注文。
 *
 * @param orderNo 注文番号
 * @param customerId 顧客 ID
 * @param productCode 商品コード
 * @param quantity 数量
 * @param amount 金額
 * @param status 状態
 * @param paymentNo 決済番号
 * @param trackingNo 伝票番号(出荷するまでは null)
 * @param orderedAt 注文の日時
 */
public record Order(String orderNo, String customerId, String productCode, int quantity, BigDecimal amount,
        OrderStatus status, String paymentNo, @Nullable String trackingNo, LocalDateTime orderedAt) {

    /** 取り消した注文を返す。 */
    public Order cancelled() {
        return new Order(orderNo, customerId, productCode, quantity, amount, OrderStatus.CANCELLED, paymentNo,
                trackingNo, orderedAt);
    }

    /** 出荷済みにした注文を返す。 */
    public Order shipped(String trackingNo) {
        return new Order(orderNo, customerId, productCode, quantity, amount, OrderStatus.SHIPPED, paymentNo,
                trackingNo, orderedAt);
    }
}
