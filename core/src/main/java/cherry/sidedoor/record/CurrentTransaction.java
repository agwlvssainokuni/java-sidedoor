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

import org.jspecify.annotations.Nullable;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.interceptor.TransactionAspectSupport;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.util.ClassUtils;

/** 動いているトランザクション。{@code spring-tx} は対象アプリにないことがあるので、このクラスと {@link TransactionCompletion} だけから使う。 */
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

    /** トランザクションが動いているか。{@code SUPPORTS} のように、名前だけが付くときは false とする。 */
    static boolean isActive() {
        return AVAILABLE && TransactionSynchronizationManager.isActualTransactionActive();
    }

    /** 動いているトランザクションが、読み取り専用か。 */
    static boolean isReadOnly() {
        return AVAILABLE && TransactionSynchronizationManager.isCurrentTransactionReadOnly();
    }

    /**
     * 動いているトランザクションが終わったときに知らせる。{@link #isActive} が true のときだけ使う。
     *
     * @param listener 取り消されたかを受け取る。例外を投げないこと
     */
    static void onCompletion(Consumer<Boolean> listener) {
        TransactionCompletion.register(listener);
    }

    /**
     * {@code @Transactional} のメソッドの処理の中で、そのトランザクションが取消しになっているか。
     *
     * <p>参加した内側の処理が取消しにしたときも、取消しになっている。{@code SUPPORTS} のように、トランザクションを始めずに
     * 名前だけが付くときは、取り消すものがないので、false とする。
     *
     * @throws RuntimeException {@code @Transactional} のメソッドの処理の外のとき
     */
    static boolean isRollbackOnly() {
        if (!AVAILABLE) {
            return false;
        }
        TransactionStatus status = TransactionAspectSupport.currentTransactionStatus();
        return status.hasTransaction() && status.isRollbackOnly();
    }
}
