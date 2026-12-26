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

import java.time.LocalDateTime;
import java.time.ZoneId;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import cherry.sidedoor.demo.shop.repository.Review;
import cherry.sidedoor.demo.shop.repository.ReviewRepository;
import cherry.sidedoor.demo.shop.repository.ReviewResult;

/** 商品の評価の業務。 */
@Service
public class ReviewService {

    private final CustomerService customerService;

    private final StockService stockService;

    private final ReviewRepository reviewRepository;

    public ReviewService(CustomerService customerService, StockService stockService,
            ReviewRepository reviewRepository) {
        this.customerService = customerService;
        this.stockService = stockService;
        this.reviewRepository = reviewRepository;
    }

    /** 顧客と商品を確かめて評価を登録する。すでにあれば、例外ではなく結果の型で知らせる。 */
    @Transactional
    public ReviewResult post(String customerId, String productCode, int rating) {
        customerService.require(customerId);
        stockService.find(productCode);
        return reviewRepository
                .insert(new Review(customerId, productCode, rating, LocalDateTime.now(ZoneId.systemDefault())));
    }
}
