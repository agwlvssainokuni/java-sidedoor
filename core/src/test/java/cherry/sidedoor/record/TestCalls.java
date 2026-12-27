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

import static org.assertj.core.api.Assertions.assertThat;

import java.lang.reflect.Method;
import java.time.OffsetDateTime;
import java.util.Collections;
import java.util.List;

import org.jspecify.annotations.Nullable;

import cherry.sidedoor.resolve.MethodNotation;
import cherry.sidedoor.value.SecretMask;
import cherry.sidedoor.value.ThrownException;
import cherry.sidedoor.value.ValueCapture;
import cherry.sidedoor.value.ValueSnapshot;
import cherry.sidedoor.value.ValueSummary;

/** 記録の組立て。テストで見ることに関わらない項目を補う。 */
public final class TestCalls {

    /** トランザクションの外で始まり、中でも始まらなかった呼出しのもの。 */
    public static final TransactionUse NO_TRANSACTION = new TransactionUse(null, false, false, false, false);

    private static final String OWN_TRANSACTION = "a.Own.tx";

    private TestCalls() {
    }

    /** 戻り値のあるメソッドの、スタブの動かない呼出しを始める。引数の名前は分からない。 */
    public static CallRecording start(RequestRecording recording, CallTarget target, @Nullable Object... arguments) {
        CallRecording call = startUnlessFull(recording, target, arguments);
        assertThat(call).isNotNull();
        return call;
    }

    /** {@link #start} と同じ。呼出しが多すぎて記録しなければ null。 */
    public static @Nullable CallRecording startUnlessFull(RequestRecording recording, CallTarget target,
            @Nullable Object... arguments) {
        return recording.start(target, OWN_TRANSACTION, false, false, null, arguments);
    }

    /** 実際のメソッドの、スタブの動かない呼出しを始める。引数の名前は分からない。 */
    public static CallRecording start(RequestRecording recording, Method method, @Nullable Object... arguments) {
        CallTarget target = new CallTarget(method.getDeclaringClass().getName(), MethodNotation.canonical(method));
        CallRecording call = recording.start(target, OWN_TRANSACTION, method.getReturnType() == void.class, false, null,
                arguments);
        assertThat(call).isNotNull();
        return call;
    }

    /**
     * 終わったリクエストの記録。例外は届いていない。
     *
     * @param handlerIndex コントローラに入ってから最初の呼出しの位置
     */
    static RequestRecord request(long id, String request, int status, int handlerIndex, CallRecord... calls) {
        return new RequestRecord(id, OffsetDateTime.parse("2026-01-02T03:04:05+09:00"), request, status, null, false,
                List.of(calls), 0, handlerIndex);
    }

    /** 終わった呼出しの記録。指定しなければ、最も外側の、引数も戻り値もない呼出しで、トランザクションとスタブは関わらない。 */
    static CallBuilder call(int index, CallTarget target) {
        return new CallBuilder(index, target);
    }

    /** 写しが消えた、古い記録のもの。例外、トランザクション、スタブはなかったものとする。 */
    public static CallRecord erased(CallRecord call) {
        ValueSnapshot omitted = new ValueSnapshot.Omitted("古い記録");
        return new CallRecord(call.index(), call.depth(), call.finishOrder(), call.target(), call.arguments(),
                Collections.nCopies(call.arguments().size(), omitted), call.inputs(), call.argumentChanges(),
                call.result(), omitted, null, NO_TRANSACTION, false, false);
    }

    /** {@link #call} の、項目の指定。 */
    static final class CallBuilder {

        private final int index;

        private final CallTarget target;

        private int depth;

        private int finishOrder;

        private RequestInputs inputs = RequestInputs.NONE;

        private @Nullable ValueSummary result;

        private @Nullable ThrownException exception;

        private TransactionUse transaction = NO_TRANSACTION;

        private boolean stubbed;

        private boolean replaced;

        private CallBuilder(int index, CallTarget target) {
            this.index = index;
            this.target = target;
            this.finishOrder = index;
        }

        CallBuilder depth(int depth) {
            this.depth = depth;
            return this;
        }

        /** 指定しなければ、呼び出した順に終わる。 */
        CallBuilder finishOrder(int finishOrder) {
            this.finishOrder = finishOrder;
            return this;
        }

        CallBuilder inputs(RequestInputs inputs) {
            this.inputs = inputs;
            return this;
        }

        /** 写しは付けない。 */
        CallBuilder result(Object value) {
            this.result = new ValueCapture(SecretMask.NONE).result("", "", value).summary();
            return this;
        }

        CallBuilder exception(@Nullable ThrownException exception) {
            this.exception = exception;
            return this;
        }

        CallBuilder transaction(TransactionUse transaction) {
            this.transaction = transaction;
            return this;
        }

        CallBuilder stubbed(boolean stubbed, boolean replaced) {
            this.stubbed = stubbed;
            this.replaced = replaced;
            return this;
        }

        CallRecord build() {
            return new CallRecord(index, depth, finishOrder, target, List.of(), List.of(), inputs, List.of(), result,
                    null, exception, transaction, stubbed, replaced);
        }
    }
}
