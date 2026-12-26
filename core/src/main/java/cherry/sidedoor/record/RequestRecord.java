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
import java.util.List;

import org.jspecify.annotations.Nullable;

/**
 * 終わったリクエストの記録。
 *
 * @param request HTTP メソッドと、クエリを含むパス
 * @param status 応答の HTTP ステータス
 * @param exception コンテナまで届いた例外。なければ null
 * @param truncated 呼出しが多すぎて、途中から記録しなかったか
 * @param calls 呼び出した順の呼出し
 * @param snapshotSize 呼出しに付けた、値の写しの大きさ
 * @param handlerIndex コントローラに入ってから最初の呼出しの位置。なければ 0
 */
public record RequestRecord(long id, OffsetDateTime startedAt, String request, int status,
        @Nullable ThrownException exception, boolean truncated, List<CallRecord> calls, int snapshotSize,
        int handlerIndex) {

    /** 値の写しを消したもの。 */
    RequestRecord withoutSnapshots() {
        return new RequestRecord(id, startedAt, request, status, exception, truncated,
                calls.stream().map(CallRecord::withoutSnapshots).toList(), 0, handlerIndex);
    }

    /**
     * リクエストを見分ける手がかりにする、最初の呼出し。
     *
     * <p>フィルタなどで行う認証は、違うリクエストでも同じ呼出しになるので、あれば、コントローラに入ってからのものとする。
     */
    public CallRecord firstCall() {
        return calls.get(handlerIndex);
    }
}
