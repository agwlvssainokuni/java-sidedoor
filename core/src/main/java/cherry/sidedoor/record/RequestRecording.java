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
import java.util.stream.Stream;

import org.jspecify.annotations.Nullable;

/**
 * 処理中のリクエストの記録。
 *
 * <p>呼出しは1つのスレッドから順に届くが、非同期の処理では、途中でそのスレッドが替わる。
 */
public final class RequestRecording {

    private static final int MAX_CALLS = 1000;

    private static final int MAX_REQUEST = 1000;

    /** 1つの戻り値の写しの、大きさの上限。 */
    private static final int MAX_SNAPSHOT = 2_000;

    /** リクエストの全体で残す写しの、大きさの上限。 */
    private static final int MAX_SNAPSHOTS = 20_000;

    private static final int INTERNAL_SERVER_ERROR = 500;

    private final OffsetDateTime startedAt = OffsetDateTime.now(ZoneId.systemDefault());

    private final String request;

    private final List<CallRecording> calls = new ArrayList<>();

    /** 終わっていない呼出しのうち、最も内側のもの。 */
    private @Nullable CallRecording innermost;

    private int finishedCount;

    /** 残した写しの大きさ。 */
    private int snapshotSize;

    private boolean truncated;

    private @Nullable ThrownException exception;

    /** 保持されている記録の番号。まだ保持されていなければ 0。{@link CallRecorder} だけが使う。 */
    long id;

    RequestRecording(String request) {
        this.request = SummaryWriter.limit(request, MAX_REQUEST);
    }

    /**
     * 呼出しの記録を始める。例外を投げない。
     *
     * @param ownTransaction この呼出しがトランザクションを始めたとすれば、そのトランザクションに付く名前
     * @param returnsVoid 戻り値のないメソッドか
     * @param stubbed スタブが動くか
     * @return 記録しないときは null
     */
    public @Nullable CallRecording start(CallTarget target, String ownTransaction, boolean returnsVoid,
            boolean stubbed, @Nullable Object[] arguments) {
        try {
            return add(target, ownTransaction, returnsVoid, stubbed, arguments);
        } catch (Throwable e) {
            return null;
        }
    }

    private synchronized @Nullable CallRecording add(CallTarget target, String ownTransaction, boolean returnsVoid,
            boolean stubbed, @Nullable Object[] arguments) {
        if (calls.size() >= MAX_CALLS) {
            truncated = true;
            return null;
        }
        String transaction = CurrentTransaction.name();
        // 同じ名前のトランザクションの中から、オーバーロードしたメソッドなどが呼ばれても、始めたのは外側の呼出しである。
        boolean startsTransaction = ownTransaction.equals(transaction)
                && !(innermost != null && ownTransaction.equals(innermost.transaction()));
        List<String> texts = Stream.of(arguments).map(argument -> ValueSummary.of(argument).text()).toList();
        List<ValueSnapshot> values = Stream.of(arguments)
                .map(argument -> snapshot(reader -> reader.readScalar(argument))).toList();
        CallRecording call = new CallRecording(this, innermost, target, texts, values, returnsVoid, transaction,
                startsTransaction, stubbed);
        calls.add(call);
        innermost = call;
        return call;
    }

    synchronized ValueSnapshot snapshot(@Nullable Object value) {
        return snapshot(reader -> reader.read(value));
    }

    synchronized ValueSnapshot snapshotThrown(Throwable thrown) {
        return snapshot(reader -> reader.readThrown(thrown));
    }

    private ValueSnapshot snapshot(Function<SnapshotReader, ValueSnapshot> read) {
        SnapshotReader reader = new SnapshotReader(Math.min(MAX_SNAPSHOT, MAX_SNAPSHOTS - snapshotSize));
        ValueSnapshot snapshot = read.apply(reader);
        if (!(snapshot instanceof ValueSnapshot.Omitted)) {
            snapshotSize += reader.size();
        }
        return snapshot;
    }

    synchronized void finish(CallRecording call, @Nullable ValueSummary result, @Nullable ValueSnapshot snapshot,
            @Nullable ThrownException thrown) {
        // 内側の呼出しの終わりを残せなかったことがあっても、ここで元の深さに戻る。
        innermost = call.parent();
        call.finish(finishedCount++, result, snapshot, thrown);
    }

    /** リクエストの処理から投げられた例外を残す。最初のものだけを残す。 */
    public synchronized void fail(Throwable e) {
        if (exception == null) {
            exception = ThrownException.of(e);
        }
    }

    /**
     * ここまでの記録を作る。
     *
     * @param status 応答のステータス。例外がコンテナまで届いたときは、これによらず 500 とする
     */
    synchronized RequestRecord toRecord(long id, int status) {
        List<CallRecording> finished = calls.stream().filter(CallRecording::isFinished).toList();
        return new RequestRecord(id, startedAt, request, exception == null ? status : INTERNAL_SERVER_ERROR, exception,
                truncated, IntStream.range(0, finished.size()).mapToObj(i -> finished.get(i).toRecord(i)).toList(),
                snapshotSize);
    }
}
