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

package cherry.sidedoor.integration.app.service;

import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ForkJoinPool;

import org.springframework.stereotype.Service;

import cherry.sidedoor.integration.app.domain.Product;
import cherry.sidedoor.integration.app.domain.ProductRepository;

/** 共通の ForkJoinPool で並行に処理する。そのスレッドのコンテキストクラスローダーでは、再起動用のクラスは見えない。 */
@Service
public class ReportService {

    private final ProductRepository products;

    public ReportService(ProductRepository products) {
        this.products = products;
    }

    public List<String> names(List<String> parts) {
        List<CompletableFuture<List<String>>> futures = parts.stream()
                .map(part -> CompletableFuture.supplyAsync(() -> find(part), ForkJoinPool.commonPool()))
                .toList();
        return futures.stream().flatMap(future -> future.join().stream()).toList();
    }

    private List<String> find(String part) {
        return products.findByNameContainingOrderByCode(part).stream().map(Product::getName).toList();
    }
}
