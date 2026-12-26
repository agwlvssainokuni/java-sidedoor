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
import java.util.Comparator;
import java.util.List;

import org.jspecify.annotations.Nullable;

import cherry.sidedoor.value.ThrownException;

/**
 * 終わったリクエストの記録。
 *
 * @param id 記録の番号({@link #number})に、対象アプリが起動した時刻を合わせたもの。起動し直しても、前の記録と重ならない
 * @param request HTTP メソッドと、クエリを含むパス
 * @param status 応答の HTTP ステータス
 * @param exception コンテナまで届いた例外。なければ null
 * @param truncated 呼出しが多すぎて、途中から記録しなかったか
 * @param calls 呼び出した順の呼出し
 * @param snapshotSize 呼出しに付けた、値の写しの大きさ
 * @param handlerIndex コントローラに入ってから最初の呼出しの位置。なければ 0
 * @param inputs リクエストの内容を見分けるための目印。写しを消しても残す
 */
public record RequestRecord(long id, OffsetDateTime startedAt, String request, int status,
        @Nullable ThrownException exception, boolean truncated, List<CallRecord> calls, int snapshotSize,
        int handlerIndex, RequestInputs inputs) {

    /** {@link #id} のうち、番号に使う桁。 */
    static final long NUMBERS = 100_000;

    private static final int BAD_REQUEST = 400;

    public RequestRecord(long id, OffsetDateTime startedAt, String request, int status,
            @Nullable ThrownException exception, boolean truncated, List<CallRecord> calls, int snapshotSize,
            int handlerIndex) {
        this(id, startedAt, request, status, exception, truncated, calls, snapshotSize, handlerIndex,
                RequestInputs.of(outermost(calls, handlerIndex)));
    }

    /** 人に見せる番号。対象アプリが起動するたびに、1から始まる。 */
    public long number() {
        return numberOf(id);
    }

    /** その {@code id} の記録の番号。 */
    public static long numberOf(long id) {
        return id % NUMBERS;
    }

    /** 失敗の応答を返したか。 */
    boolean isFailed() {
        return status >= BAD_REQUEST;
    }

    /** スタブで結果を差し替えた呼出しがあるか。 */
    public boolean isReplaced() {
        return calls.stream().anyMatch(CallRecord::replaced);
    }

    /**
     * 引数の値の違うリクエストか。毎回変わりそうな値の違いは見ない。
     *
     * <p>片方に引数がなければ、違うとは言えない。引数のない処理でも、失敗したときだけ、エラー応答の処理に引数があることが多い。
     */
    public boolean differsInArguments(RequestRecord other) {
        return !other.inputs.values().isEmpty() && inputs.distanceFrom(other.inputs).values() > 0;
    }

    /** 値の写しを消したもの。 */
    RequestRecord withoutSnapshots() {
        return new RequestRecord(id, startedAt, request, status, exception, truncated,
                calls.stream().map(CallRecord::withoutSnapshots).toList(), 0, handlerIndex, inputs);
    }

    /**
     * コントローラから直に呼んだ処理。その内側の呼出しは含まない。
     *
     * <p>フィルタなどで行う認証は、違うリクエストでも同じ呼出しになるので、あれば、コントローラに入ってからのものとする。
     */
    public List<CallRecord> outermostCalls() {
        return outermost(calls, handlerIndex);
    }

    private static List<CallRecord> outermost(List<CallRecord> calls, int handlerIndex) {
        return calls.isEmpty() ? List.of() : calls.stream().skip(handlerIndex)
                .filter(call -> call.depth() == calls.get(handlerIndex).depth()).toList();
    }

    /**
     * リクエストを代表する呼出し。{@link #outermostCalls} のうち、内側の呼出しが最も多いもの。同じなら、引数のあるもの、先のもの。
     *
     * <p>利用者や接続元を調べるだけの補助の処理が、先に呼ばれることがあるためである。
     */
    public CallRecord mainCall() {
        return outermostCalls().stream().max(Comparator.comparingLong(this::nested)
                .thenComparing(call -> !call.arguments().isEmpty())).orElseThrow();
    }

    private long nested(CallRecord call) {
        return calls.stream().skip(call.index() + 1L).takeWhile(each -> each.depth() > call.depth()).count();
    }
}
