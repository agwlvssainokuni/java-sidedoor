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

package cherry.sidedoor.demo.shop.memory;

import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import org.springframework.stereotype.Component;

/** 決済を受け付けた注文番号。メモリだけに持つので、トランザクションを取り消しても戻らない。 */
@Component
public class AcceptedPayments {

    private final Set<String> orderNos = ConcurrentHashMap.newKeySet();

    /** 受け付ける。新しい番号なら true、受け付け済みなら false を返す。 */
    public boolean add(String orderNo) {
        return orderNos.add(orderNo);
    }

    /** 外す。受け付けていた番号なら true、そうでなければ false を返す。 */
    public boolean remove(String orderNo) {
        return orderNos.remove(orderNo);
    }

    public void clear() {
        orderNos.clear();
    }
}
