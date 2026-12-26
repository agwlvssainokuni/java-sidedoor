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

import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** 評価の登録。 */
@Repository
public class ReviewRepository {

    private final JdbcClient jdbc;

    public ReviewRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /** 評価を登録する。主キーが重複したときは、例外ではなく {@link ReviewResult.AlreadyPosted} を返す。 */
    public ReviewResult insert(Review review) {
        try {
            jdbc.sql("insert into review (customer_id, product_code, rating, posted_at)"
                    + " values (:customerId, :productCode, :rating, :postedAt)")
                    .param("customerId", review.customerId()).param("productCode", review.productCode())
                    .param("rating", review.rating()).param("postedAt", review.postedAt()).update();
            return new ReviewResult.Posted(review);
        } catch (DuplicateKeyException e) {
            return new ReviewResult.AlreadyPosted();
        }
    }
}
