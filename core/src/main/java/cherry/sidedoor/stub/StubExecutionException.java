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

package cherry.sidedoor.stub;

import org.jspecify.annotations.Nullable;

/** スタブのスクリプトを実行できなかった、または結果を戻り値の型へ変換できなかったことを表す例外。 */
public class StubExecutionException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    private final transient @Nullable Stub stub;

    private final String reason;

    /** @param reason 失敗した理由。スタブの一覧にも示す */
    StubExecutionException(Stub stub, String reason, @Nullable Throwable cause) {
        super("スタブが失敗しました: %s: %s".formatted(stub, reason), cause);
        this.stub = stub;
        this.reason = reason;
    }

    String reason() {
        return reason;
    }

    /** そのスタブ自身が失敗したか。{@code proceed()} で動かした、次のスタブの失敗なら false。 */
    boolean isFailureOf(Stub each) {
        return stub == each;
    }
}
