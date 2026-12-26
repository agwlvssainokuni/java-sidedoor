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

import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;
import java.util.stream.IntStream;

import org.jspecify.annotations.Nullable;

import cherry.sidedoor.value.CapturedArguments;
import cherry.sidedoor.value.SecretMask;
import cherry.sidedoor.value.ThrownException;
import cherry.sidedoor.value.ValueCapture;
import cherry.sidedoor.value.ValueCapture.Captured;
import cherry.sidedoor.value.ValueSnapshot;
import cherry.sidedoor.value.ValueSummary;

/**
 * 処理中のリクエストの記録。
 *
 * <p>呼出しは1つのスレッドから順に届くが、非同期の処理では、途中でそのスレッドが替わる。
 */
public final class RequestRecording {

    private static final int MAX_CALLS = 1000;

    private static final int MAX_REQUEST = 1000;

    private static final int INTERNAL_SERVER_ERROR = 500;

    private final ValueCapture capture;

    private final OffsetDateTime startedAt = OffsetDateTime.now(ZoneId.systemDefault());

    private final String request;

    private final List<CallRecording> calls = new ArrayList<>();

    /** 終わっていない呼出しのうち、最も内側のもの。 */
    private @Nullable CallRecording innermost;

    private int finishedCount;

    /** コントローラに入ったときに、終わっていなかった呼出しのうち、最も内側のもの。フィルタそのものを横取りしているときにある。 */
    private @Nullable CallRecording handler;

    /** 残した {@link RequestInputs} の、値の数。 */
    private int inputCount;

    /** コントローラに入る前の呼出しの数。まだ入っていなければ -1。 */
    private int beforeHandler = -1;

    private boolean truncated;

    private @Nullable ThrownException exception;

    /** 保持されている記録の番号。まだ保持されていなければ 0。{@link CallRecorder} だけが使う。 */
    long id;

    RequestRecording(String request, SecretMask mask) {
        this.capture = new ValueCapture(mask);
        this.request = capture.request(request, MAX_REQUEST);
    }

    /**
     * 呼出しの記録を始める。例外を投げない。
     *
     * @param ownTransaction この呼出しがトランザクションを始めたとすれば、そのトランザクションに付く名前
     * @param returnsVoid 戻り値のないメソッドか
     * @param stubbed スタブが動くか
     * @param parameters 引数の名前。分からなければ null
     * @return 記録しないときは null
     */
    public @Nullable CallRecording start(CallTarget target, String ownTransaction, boolean returnsVoid,
            boolean stubbed, String @Nullable [] parameters, @Nullable Object[] arguments) {
        try {
            return add(target, ownTransaction, returnsVoid, stubbed, parameters, arguments);
        } catch (Throwable e) {
            return null;
        }
    }

    private synchronized @Nullable CallRecording add(CallTarget target, String ownTransaction, boolean returnsVoid,
            boolean stubbed, String @Nullable [] parameters, @Nullable Object[] arguments) {
        if (calls.size() >= MAX_CALLS) {
            truncated = true;
            return null;
        }
        String transaction = CurrentTransaction.name();
        // 同じ名前のトランザクションの中から、オーバーロードしたメソッドなどが呼ばれても、始めたのは外側の呼出しである。
        boolean startsTransaction = ownTransaction.equals(transaction)
                && !(innermost != null && ownTransaction.equals(innermost.transaction()));
        CapturedArguments captured = capture.arguments(target.className(), target.method(), parameters, arguments);
        boolean transactionActive = CurrentTransaction.isActive();
        boolean readOnly = CurrentTransaction.isReadOnly();
        if (transactionActive && !startsTransaction && innermost != null) {
            innermost.enteredInTransaction(readOnly);
        }
        CallRecording call = new CallRecording(this, innermost, target, captured,
                innermost == handler ? inputs(captured) : RequestInputs.NONE, returnsVoid, transaction,
                startsTransaction, transactionActive, readOnly, stubbed);
        calls.add(call);
        innermost = call;
        return call;
    }

    /** コントローラから直に呼んだ処理の、引数の値の目印。 */
    private RequestInputs inputs(CapturedArguments captured) {
        if (inputCount >= RequestInputs.MAX_INPUTS) {
            return RequestInputs.NONE;
        }
        RequestInputs inputs = RequestInputs.of(captured.summaries(), capture.contents(captured));
        inputCount += inputs.values().size();
        return inputs;
    }

    synchronized Captured captureResult(CallTarget target, @Nullable Object value) {
        return capture.result(target.className(), target.method(), value);
    }

    ThrownException thrown(Throwable thrown) {
        return capture.thrown(thrown);
    }

    synchronized ValueSnapshot contentsOf(Throwable thrown) {
        return capture.contentsOf(thrown);
    }

    synchronized void finish(CallRecording call, @Nullable ValueSummary result, @Nullable ValueSnapshot snapshot,
            @Nullable ThrownException thrown) {
        // 内側の呼出しの終わりを残せなかったことがあっても、ここで元の深さに戻る。
        innermost = call.parent();
        call.finish(finishedCount++, result, snapshot, thrown);
    }

    /** これからコントローラに入ることを残す。非同期の処理の再開などで、もう一度入るときは、何もしない。 */
    public synchronized void enterHandler() {
        if (beforeHandler < 0) {
            beforeHandler = calls.size();
            handler = innermost;
            inputCount = 0;
        }
    }

    /** リクエストの処理から投げられた例外を残す。最初のものだけを残す。 */
    public synchronized void fail(Throwable e) {
        if (exception == null) {
            exception = thrown(e);
        }
    }

    /**
     * ここまでの記録を作る。
     *
     * @param status 応答のステータス。例外がコンテナまで届いたときは、これによらず 500 とする
     */
    synchronized RequestRecord toRecord(long id, int status) {
        List<CallRecording> finished = calls.stream().filter(CallRecording::isFinished).toList();
        int skipped = (int) calls.stream().limit(Math.max(beforeHandler, 0)).filter(CallRecording::isFinished).count();
        return new RequestRecord(id, startedAt, request, exception == null ? status : INTERNAL_SERVER_ERROR, exception,
                truncated, IntStream.range(0, finished.size()).mapToObj(i -> finished.get(i).toRecord(i)).toList(),
                capture.size(), skipped < finished.size() ? skipped : 0);
    }
}
