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

import java.util.Optional;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** 商品と在庫の参照・更新。 */
@Repository
public class StockRepository {

    private final JdbcClient jdbc;

    public StockRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public Optional<Stock> findByProductCode(String productCode) {
        return jdbc.sql("select product_code, name, unit_price, quantity from stock where product_code = :code")
                .param("code", productCode)
                .query((rs, n) -> new Stock(rs.getString("product_code"), rs.getString("name"),
                        rs.getBigDecimal("unit_price"), rs.getInt("quantity")))
                .optional();
    }

    /**
     * 在庫が足りるときだけ減らす。
     *
     * @return 更新した件数。在庫が足りなければ 0
     */
    public int decrease(String productCode, int quantity) {
        return jdbc.sql("update stock set quantity = quantity - :quantity"
                + " where product_code = :code and quantity >= :quantity").param("quantity", quantity)
                .param("code", productCode).update();
    }

    /**
     * 在庫を戻す。
     *
     * @return 更新した件数
     */
    public int increase(String productCode, int quantity) {
        return jdbc.sql("update stock set quantity = quantity + :quantity where product_code = :code")
                .param("quantity", quantity).param("code", productCode).update();
    }
}
