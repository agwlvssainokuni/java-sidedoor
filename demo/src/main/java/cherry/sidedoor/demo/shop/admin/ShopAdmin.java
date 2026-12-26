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

package cherry.sidedoor.demo.shop.admin;

import java.time.LocalDateTime;

import javax.sql.DataSource;

import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import cherry.sidedoor.demo.shop.memory.AcceptedPayments;
import cherry.sidedoor.demo.shop.memory.BookedOrders;
import cherry.sidedoor.demo.shop.repository.Customer;
import cherry.sidedoor.demo.shop.repository.Order;
import cherry.sidedoor.demo.shop.repository.OrderStatus;
import cherry.sidedoor.demo.shop.repository.Review;
import cherry.sidedoor.demo.shop.repository.Staff;
import cherry.sidedoor.demo.shop.repository.Stock;

/**
 * 一覧の取得と、初期の状態への復帰。
 *
 * <p>横取り点の service・repository・external を通らず、データベースを直接読み書きする。
 */
@Component
public class ShopAdmin {

    private final JdbcClient jdbc;

    private final DataSource dataSource;

    private final AcceptedPayments acceptedPayments;

    private final BookedOrders bookedOrders;

    public ShopAdmin(JdbcClient jdbc, DataSource dataSource, AcceptedPayments acceptedPayments,
            BookedOrders bookedOrders) {
        this.jdbc = jdbc;
        this.dataSource = dataSource;
        this.acceptedPayments = acceptedPayments;
        this.bookedOrders = bookedOrders;
    }

    @Transactional(readOnly = true)
    public ShopSnapshot snapshot() {
        return new ShopSnapshot(
                jdbc.sql("select id, name, address, email from customer order by id")
                        .query((rs, n) -> new Customer(rs.getString("id"), rs.getString("name"),
                                rs.getString("address"), rs.getString("email")))
                        .list(),
                jdbc.sql("select id, name from staff order by id")
                        .query((rs, n) -> new Staff(rs.getString("id"), rs.getString("name"))).list(),
                jdbc.sql("select product_code, name, unit_price, quantity from stock order by product_code")
                        .query((rs, n) -> new Stock(rs.getString("product_code"), rs.getString("name"),
                                rs.getBigDecimal("unit_price"), rs.getInt("quantity")))
                        .list(),
                jdbc.sql("select order_no, customer_id, product_code, quantity, amount, status, payment_no,"
                        + " tracking_no, ordered_at from orders order by ordered_at desc, order_no desc")
                        .query((rs, n) -> new Order(rs.getString("order_no"), rs.getString("customer_id"),
                                rs.getString("product_code"), rs.getInt("quantity"), rs.getBigDecimal("amount"),
                                OrderStatus.valueOf(rs.getString("status")), rs.getString("payment_no"),
                                rs.getString("tracking_no"), rs.getObject("ordered_at", LocalDateTime.class)))
                        .list(),
                jdbc.sql("select customer_id, product_code, rating, posted_at from review"
                        + " order by customer_id, product_code")
                        .query((rs, n) -> new Review(rs.getString("customer_id"), rs.getString("product_code"),
                                rs.getInt("rating"), rs.getObject("posted_at", LocalDateTime.class)))
                        .list());
    }

    /** 表を初期データ({@code data.sql})に戻し、決済と配送業者の番号を消す。 */
    @Transactional
    public synchronized void reset() {
        jdbc.sql("delete from review").update();
        jdbc.sql("delete from orders").update();
        jdbc.sql("delete from stock").update();
        jdbc.sql("delete from customer").update();
        jdbc.sql("delete from staff").update();
        ResourceDatabasePopulator populator = new ResourceDatabasePopulator(new ClassPathResource("data.sql"));
        populator.setSqlScriptEncoding("UTF-8");
        populator.execute(dataSource);
        acceptedPayments.clear();
        bookedOrders.clear();
    }
}
