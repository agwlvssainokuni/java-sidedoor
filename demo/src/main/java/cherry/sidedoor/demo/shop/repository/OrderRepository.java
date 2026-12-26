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

import java.sql.Types;
import java.time.LocalDateTime;
import java.util.Optional;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** 注文の参照・登録・更新。 */
@Repository
public class OrderRepository {

    private final JdbcClient jdbc;

    public OrderRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public Optional<Order> findByOrderNo(String orderNo) {
        return jdbc.sql("select order_no, customer_id, product_code, quantity, amount, status, payment_no,"
                + " tracking_no, ordered_at from orders where order_no = :orderNo").param("orderNo", orderNo)
                .query((rs, n) -> new Order(rs.getString("order_no"), rs.getString("customer_id"),
                        rs.getString("product_code"), rs.getInt("quantity"), rs.getBigDecimal("amount"),
                        OrderStatus.valueOf(rs.getString("status")), rs.getString("payment_no"),
                        rs.getString("tracking_no"), rs.getObject("ordered_at", LocalDateTime.class)))
                .optional();
    }

    /** 注文を登録する。同じ注文番号があれば {@code DuplicateKeyException} になる。 */
    public void insert(Order order) {
        jdbc.sql("insert into orders (order_no, customer_id, product_code, quantity, amount, status, payment_no,"
                + " tracking_no, ordered_at) values (:orderNo, :customerId, :productCode, :quantity, :amount,"
                + " :status, :paymentNo, :trackingNo, :orderedAt)").param("orderNo", order.orderNo())
                .param("customerId", order.customerId()).param("productCode", order.productCode())
                .param("quantity", order.quantity()).param("amount", order.amount())
                .param("status", order.status().name()).param("paymentNo", order.paymentNo())
                .param("trackingNo", order.trackingNo(), Types.VARCHAR)
                .param("orderedAt", order.orderedAt()).update();
    }

    /**
     * 出荷済みにする。
     *
     * @return 更新した件数
     */
    public int markShipped(String orderNo, String trackingNo) {
        return jdbc.sql("update orders set status = 'SHIPPED', tracking_no = :trackingNo where order_no = :orderNo")
                .param("trackingNo", trackingNo).param("orderNo", orderNo).update();
    }

    /**
     * 取消し済みにする。
     *
     * @return 更新した件数
     */
    public int markCancelled(String orderNo) {
        return jdbc.sql("update orders set status = 'CANCELLED' where order_no = :orderNo")
                .param("orderNo", orderNo).update();
    }
}
