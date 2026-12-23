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

package cherry.sidedoor.integration.app.domain;

import java.util.List;
import java.util.NoSuchElementException;
import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;

public interface ProductRepository extends JpaRepository<Product, Long> {

    /** 一部の項目だけを取り出す。 */
    interface NameOnly {

        String getName();
    }

    Optional<Product> findByCode(String code);

    List<Product> findByNameContainingOrderByCode(String part);

    List<NameOnly> findNamesByCodeIn(List<String> codes);

    default Product require(String code) {
        return findByCode(code).orElseThrow(() -> new NoSuchElementException("商品がありません: " + code));
    }
}
