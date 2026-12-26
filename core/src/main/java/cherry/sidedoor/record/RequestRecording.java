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

import cherry.sidedoor.record.SecretMask.Scope;

/**
 * 処理中のリクエストの記録。
 *
 * <p>呼出しは1つのスレッドから順に届くが、非同期の処理では、途中でそのスレッドが替わる。
 */
public final class RequestRecording {

    private static final int MAX_CALLS = 1000;

    private static final int MAX_REQUEST = 1000;

    /** 1つの戻り値の写しの、大きさの上限。 */
    private static final int MAX_RESULT = 2_000;

    /** 1つの引数の写しの、大きさの上限。項目の中をたどらないので、{@link #MAX_RESULT} より小さくてよい。 */
    private static final int MAX_ARGUMENT = 1_000;

    /** リクエストの全体で残す写しの、大きさの上限。戻り値と引数を、別々に数える。 */
    private static final int MAX_SNAPSHOTS = 20_000;

    private static final int INTERNAL_SERVER_ERROR = 500;

    private final SecretMask mask;

    private final OffsetDateTime startedAt = OffsetDateTime.now(ZoneId.systemDefault());

    private final String request;

    private final List<CallRecording> calls = new ArrayList<>();

    /** 終わっていない呼出しのうち、最も内側のもの。 */
    private @Nullable CallRecording innermost;

    private int finishedCount;

    /** コントローラに入る前の呼出しの数。まだ入っていなければ -1。 */
    private int beforeHandler = -1;

    private final Snapshots results = new Snapshots(MAX_RESULT);

    /** 引数の写しのために、戻り値を写せなくならないようにする。 */
    private final Snapshots argumentValues = new Snapshots(MAX_ARGUMENT);

    private boolean truncated;

    private @Nullable ThrownException exception;

    /** 保持されている記録の番号。まだ保持されていなければ 0。{@link CallRecorder} だけが使う。 */
    long id;

    /** 残した写しの大きさを数え、上限を超えるものを写さない。 */
    private final class Snapshots {

        /** 1つの写しの上限。 */
        private final int limit;

        /** 残した写しの大きさ。 */
        private int size;

        Snapshots(int limit) {
            this.limit = limit;
        }

        ValueSnapshot take(Function<SnapshotReader, ValueSnapshot> read) {
            SnapshotReader reader = new SnapshotReader(mask, Math.min(limit, MAX_SNAPSHOTS - size));
            ValueSnapshot snapshot = read.apply(reader);
            if (!(snapshot instanceof ValueSnapshot.Omitted)) {
                size += reader.size();
            }
            return snapshot;
        }
    }

    RequestRecording(String request, SecretMask mask) {
        this.mask = mask;
        this.request = SummaryWriter.limit(mask.maskQuery(request), MAX_REQUEST);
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
        List<Scope> scopes = mask.argumentScopes(target, parameters, arguments);
        List<String> texts = IntStream.range(0, arguments.length)
                .mapToObj(i -> ValueSummary.of(arguments[i], mask, scopes.get(i)).text()).toList();
        List<ValueSnapshot> values = IntStream.range(0, arguments.length)
                .mapToObj(i -> argumentValues.take(reader -> reader.readArgument(arguments[i], scopes.get(i))))
                .toList();
        boolean transactionActive = CurrentTransaction.isActive();
        boolean readOnly = CurrentTransaction.isReadOnly();
        if (transactionActive && !startsTransaction && innermost != null) {
            innermost.enteredInTransaction(readOnly);
        }
        CallRecording call = new CallRecording(this, innermost, target, texts, values, returnsVoid, transaction,
                startsTransaction, transactionActive, readOnly, stubbed);
        calls.add(call);
        innermost = call;
        return call;
    }

    ValueSummary summary(@Nullable Object value, CallTarget target) {
        return ValueSummary.of(value, mask, mask.resultScope(target));
    }

    synchronized ValueSnapshot snapshot(@Nullable Object value, CallTarget target) {
        return results.take(reader -> reader.read(value, mask.resultScope(target)));
    }

    ThrownException thrown(Throwable thrown) {
        return ThrownException.of(thrown, mask);
    }

    synchronized ValueSnapshot snapshotThrown(Throwable thrown) {
        return results.take(reader -> reader.readThrown(thrown));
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
                results.size + argumentValues.size, skipped < finished.size() ? skipped : 0);
    }
}
