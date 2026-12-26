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

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.time.ZoneId;

import org.springframework.stereotype.Component;

import cherry.sidedoor.demo.shop.memory.AcceptedPayments;

/** 決済サービスの代わり。受け付けた注文番号をメモリに持つ。トランザクションを取り消しても戻らない。 */
@Component
public class PaymentGateway {

    private final AcceptedPayments accepted;

    public PaymentGateway(AcceptedPayments accepted) {
        this.accepted = accepted;
    }

    /**
     * 決済する。
     *
     * @throws DuplicatePaymentException 同じ注文番号を受け付け済みのとき
     */
    public PaymentReceipt charge(String orderNo, BigDecimal amount) {
        if (!accepted.add(orderNo)) {
            throw new DuplicatePaymentException(orderNo);
        }
        return new PaymentReceipt("PAY-" + orderNo, orderNo, amount, LocalDateTime.now(ZoneId.systemDefault()));
    }

    /**
     * 返金する。
     *
     * @throws AlreadyRefundedException 受け付けていない注文番号か、返金済みのとき
     */
    public void refund(String orderNo) {
        if (!accepted.remove(orderNo)) {
            throw new AlreadyRefundedException(orderNo);
        }
    }
}
