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

/** 処理中の呼出しとトランザクションの関わり。終わった呼出しの {@link TransactionUse} の元になる。 */
final class TransactionTrace {

    private final @Nullable String name;

    private final boolean starts;

    /** 始まった時点で、トランザクションが動いていたか。 */
    private final boolean active;

    /** この呼出しの中で、トランザクションが始まったか。 */
    private boolean inside;

    /** 始めたか、中で始まったトランザクションに、読み取り専用でないものがあるか。 */
    private boolean updatable;

    /** 中で始まったトランザクションが終わるのを待っているか。 */
    private boolean awaitsCompletion;

    /** 始めたか、中で始まったトランザクションが取消しになっていたか。例外を投げたときは false。 */
    private boolean rolledBack;

    private TransactionTrace(@Nullable String name, boolean starts, boolean active, boolean readOnly) {
        this.name = name;
        this.starts = starts;
        this.active = active;
        this.updatable = starts && !readOnly;
    }

    /**
     * 呼出しが始まった。そのトランザクションが、1つ外側の呼出しの中で始まったものなら、外側にも残す。
     *
     * @param ownName この呼出しがトランザクションを始めたとすれば、そのトランザクションに付く名前
     * @param name 動いているトランザクションの名前。なければ null
     * @param outer 1つ外側の呼出しのもの。なければ null
     */
    static TransactionTrace start(String ownName, @Nullable String name, @Nullable TransactionTrace outer) {
        // 同じ名前のトランザクションの中から、オーバーロードしたメソッドなどが呼ばれても、始めたのは外側の呼出しである。
        boolean starts = ownName.equals(name) && !(outer != null && ownName.equals(outer.name));
        boolean active = CurrentTransaction.isActive();
        boolean readOnly = CurrentTransaction.isReadOnly();
        if (active && !starts && outer != null) {
            outer.enteredInTransaction(readOnly);
        }
        return new TransactionTrace(name, starts, active, readOnly);
    }

    /** 直に内側の呼出しが、トランザクションの中で始まった。その呼出しが始めたものを除く。 */
    private void enteredInTransaction(boolean readOnly) {
        if (active) {
            return;
        }
        inside = true;
        updatable |= !readOnly;
        if (awaitsCompletion) {
            return;
        }
        try {
            CurrentTransaction.onCompletion(cancelled -> {
                awaitsCompletion = false;
                rolledBack |= cancelled;
            });
            awaitsCompletion = true;
        } catch (Throwable e) {
            // 取消しになったかが分からないだけで、ほかの項目は残す。
        }
    }

    /** 正常に戻った。例外を投げない。 */
    void returned() {
        rolledBack |= starts && isRollbackOnly();
    }

    /** 今のトランザクションが取消しになっているか。調べられなければ、ほかの項目は残せるよう、false とする。 */
    private static boolean isRollbackOnly() {
        try {
            return CurrentTransaction.isRollbackOnly();
        } catch (Throwable e) {
            return false;
        }
    }

    /** 例外を投げた。 */
    void threw() {
        rolledBack = false;
    }

    TransactionUse toUse() {
        return new TransactionUse(name, starts, inside, updatable, rolledBack);
    }
}
