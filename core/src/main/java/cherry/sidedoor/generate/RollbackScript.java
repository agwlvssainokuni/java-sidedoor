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

package cherry.sidedoor.generate;

/** 元の処理を最後まで動かし、データベースの更新だけを取り消すスタブのスクリプト。 */
public final class RollbackScript {

    /** スタブが、対象のメソッドのトランザクションの中で動くとき。 */
    private static final String CURRENT = """
            const tx = Java.type('org.springframework.transaction.interceptor.TransactionAspectSupport').currentTransactionStatus()
            const result = proceed()
            tx.flush()            // JPA で、まだ送っていない SQL を送る
            tx.setRollbackOnly()  // 更新だけを取り消す
            result
            """;

    /** スタブが動く時点では、まだ始まっていないとき。外側に作って、中のものをまとめる。 */
    private static final String SURROUNDING = """
            const manager = appctx.getBean(Java.type('org.springframework.transaction.PlatformTransactionManager').class)
            const Template = Java.type('org.springframework.transaction.support.TransactionTemplate')
            new Template(manager).execute(tx => {
                const result = proceed()
                tx.flush()            // JPA で、まだ送っていない SQL を送る
                tx.setRollbackOnly()  // 更新だけを取り消す
                return result
            })
            """;

    private RollbackScript() {
    }

    /**
     * スクリプトを得る。
     *
     * @param transactionInside トランザクションが、メソッドの中で始まるか
     */
    public static String of(boolean transactionInside) {
        return (transactionInside ? SURROUNDING : CURRENT).strip();
    }
}
