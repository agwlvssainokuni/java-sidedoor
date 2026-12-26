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

import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/**
 * 注文の要求。
 *
 * @param orderNo 注文番号
 * @param customerId 顧客 ID
 * @param productCode 商品コード
 * @param quantity 数量。省略したときも理由を返せるよう、基本型にしない
 */
public record PlaceOrderRequest(
        @NotBlank(message = "注文番号を指定してください") @Size(max = 40, message = "注文番号は40文字以内にしてください") String orderNo,
        @NotBlank(message = "顧客を指定してください") String customerId,
        @NotBlank(message = "商品を指定してください") String productCode,
        @NotNull(message = "数量は1以上にしてください") @Min(value = 1, message = "数量は1以上にしてください") Integer quantity) {
}
