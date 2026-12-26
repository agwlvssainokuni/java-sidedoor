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

import java.util.function.Consumer;

import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * トランザクションが終わったときの通知。
 *
 * <p>{@code spring-tx} のクラスを継承するので、{@link CurrentTransaction} と一緒に読み込まれないよう、入れ子にしない。
 */
final class TransactionCompletion implements TransactionSynchronization {

    private final Consumer<Boolean> listener;

    private TransactionCompletion(Consumer<Boolean> listener) {
        this.listener = listener;
    }

    /** 動いているトランザクションに登録する。 */
    static void register(Consumer<Boolean> listener) {
        TransactionSynchronizationManager.registerSynchronization(new TransactionCompletion(listener));
    }

    @Override
    public void afterCompletion(int status) {
        listener.accept(status == STATUS_ROLLED_BACK);
    }
}
