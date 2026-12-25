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

package cherry.sidedoor.demo.shop.external;

import java.time.LocalDate;
import java.time.ZoneId;

import org.springframework.stereotype.Component;

import cherry.sidedoor.demo.shop.memory.BookedOrders;

/** 運送会社の代わり。予約した注文番号をメモリに持つ。トランザクションを取り消しても戻らない。 */
@Component
public class CarrierClient {

    private final BookedOrders booked;

    public CarrierClient(BookedOrders booked) {
        this.booked = booked;
    }

    /**
     * 集荷を予約する。
     *
     * @throws AlreadyBookedException 同じ注文番号を予約済みのとき
     */
    public Booking book(String orderNo, String address) {
        if (!booked.add(orderNo)) {
            throw new AlreadyBookedException(orderNo);
        }
        return new Booking("TRK-" + orderNo, LocalDate.now(ZoneId.systemDefault()).plusDays(1));
    }
}
