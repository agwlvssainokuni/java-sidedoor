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

import cherry.sidedoor.demo.shop.repository.Stock;
import cherry.sidedoor.demo.shop.repository.StockRepository;

/** 在庫の業務。 */
@Service
public class StockService {

    private final StockRepository stockRepository;

    public StockService(StockRepository stockRepository) {
        this.stockRepository = stockRepository;
    }

    public Stock find(String productCode) {
        return stockRepository.findByProductCode(productCode)
                .orElseThrow(() -> new NotFoundException("商品が見つかりません: " + productCode));
    }

    /**
     * 在庫を引き当てる。
     *
     * @return 引き当てる前の商品と在庫
     * @throws OutOfStockException 在庫が足りないとき
     */
    public Stock reserve(String productCode, int quantity) {
        Stock stock = find(productCode);
        if (stockRepository.decrease(productCode, quantity) == 0) {
            throw new OutOfStockException(productCode, quantity);
        }
        return stock;
    }
}
