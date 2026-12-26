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

import java.util.List;

import org.jspecify.annotations.Nullable;

import cherry.sidedoor.value.ArgumentChange;
import cherry.sidedoor.value.ThrownException;
import cherry.sidedoor.value.ValueSnapshot;
import cherry.sidedoor.value.ValueSummary;

/**
 * 終わった呼出しの記録。
 *
 * @param index リクエストの中での、呼び出した順
 * @param depth 入れ子の深さ
 * @param finishOrder リクエストの中での、終わった順
 * @param argumentValues 引数の写し。標準の1つの値と null と、オブジェクトが直に持つそれらのほかは、写さない
 * @param inputs リクエストの内容を見分けるための、引数の値の目印。コントローラから直に呼んだものだけに付ける。写しを消しても残す
 * @param argumentChanges 正常に戻るまでに、元の処理が書き換えた、引数のオブジェクトの項目
 * @param result 戻り値。戻り値のないメソッドと、例外を投げた呼出しでは null
 * @param snapshot 戻り値の写し。例外を投げた呼出しでは、例外の、メッセージのほかの内容の写し。どちらもなければ null
 * @param exception 投げた例外。正常に戻ったときは null
 * @param transaction 呼出しの時点で動いていたトランザクションの名前。なければ null
 * @param startsTransaction そのトランザクションを始めたメソッドの呼出しか
 * @param transactionInside 始まった時点では動いていなかったトランザクションが、呼出しの中で始まったか。{@code TransactionTemplate} を
 *     使うメソッドなど
 * @param updatable 呼出しが始めたか、中で始まったトランザクションに、読み取り専用でないものがあるか
 * @param stubbed スタブが動いたか
 * @param replaced スタブが結果を差し替えたか。スタブが動いても、元の処理の結果をそのまま渡したときは false
 * @param rolledBack 正常に戻ったが、その呼出しが始めたか、中で始まったトランザクションが、取消しになっていたか
 */
public record CallRecord(int index, int depth, int finishOrder, CallTarget target, List<String> arguments,
        List<ValueSnapshot> argumentValues, RequestInputs inputs, List<ArgumentChange> argumentChanges,
        @Nullable ValueSummary result, @Nullable ValueSnapshot snapshot, @Nullable ThrownException exception,
        @Nullable String transaction, boolean startsTransaction, boolean transactionInside, boolean updatable,
        boolean stubbed, boolean replaced, boolean rolledBack) {

    /** 写しを消したもの。戻り値が同じかどうかは、消した後も比べられる。 */
    CallRecord withoutSnapshots() {
        String reason = "古い記録なので、写しを消しました";
        ValueSnapshot omitted = new ValueSnapshot.Omitted(reason);
        return new CallRecord(index, depth, finishOrder, target, arguments,
                argumentValues.stream().map(_ -> omitted).toList(), inputs, argumentChanges, result,
                snapshot == null ? null : snapshot.discarded(reason), exception, transaction, startsTransaction,
                transactionInside, updatable, stubbed, replaced, rolledBack);
    }
}
