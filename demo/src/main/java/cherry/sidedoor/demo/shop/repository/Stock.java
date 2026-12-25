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

/**
 * 商品と在庫。
 *
 * @param productCode 商品コード
 * @param name 商品名
 * @param unitPrice 単価
 * @param quantity 在庫数
 */
public record Stock(String productCode, String name, BigDecimal unitPrice, int quantity) {
}
