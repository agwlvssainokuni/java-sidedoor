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

package cherry.sidedoor.record;

import org.jspecify.annotations.Nullable;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.util.ClassUtils;

/** 動いているトランザクション。{@code spring-tx} は対象アプリにないことがあるので、このクラスだけから使う。 */
final class CurrentTransaction {

    private static final boolean AVAILABLE = ClassUtils.isPresent(
            "org.springframework.transaction.support.TransactionSynchronizationManager",
            CurrentTransaction.class.getClassLoader());

    private CurrentTransaction() {
    }

    /** 名前。トランザクションがないか、名前がなければ null。 */
    static @Nullable String name() {
        return AVAILABLE ? TransactionSynchronizationManager.getCurrentTransactionName() : null;
    }
}
