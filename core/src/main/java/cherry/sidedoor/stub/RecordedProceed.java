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

import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.Set;

import org.jspecify.annotations.Nullable;

import cherry.sidedoor.record.CallRecording;
import cherry.sidedoor.script.OriginalCall;

/** スタブのスクリプトから呼ばれる元の処理。スタブがその結果をそのまま渡したことを、記録に残す。 */
final class RecordedProceed implements OriginalCall {

    private final OriginalCall original;

    private final CallRecording call;

    /** 例外を投げずに戻ったことがあるか。 */
    private boolean returned;

    private final Set<Throwable> thrown = Collections.newSetFromMap(new IdentityHashMap<>());

    RecordedProceed(OriginalCall original, CallRecording call) {
        this.original = original;
        this.call = call;
    }

    @Override
    public @Nullable Object proceed() throws Throwable {
        try {
            Object result = original.proceed();
            returned = true;
            return result;
        } catch (Throwable e) {
            try {
                thrown.add(e);
            } catch (Throwable failure) {
                // 差し替えたとみなすだけで、元の例外を渡す。
            }
            throw e;
        }
    }

    /** スタブが、元の処理の返した値そのものを返す。 */
    void passedValue() {
        call.passedThrough();
    }

    /** 戻り値のないメソッドのスタブが、正常に終わった。 */
    void finished() {
        if (returned) {
            call.passedThrough();
        }
    }

    /** スタブが例外を投げる。 */
    void threw(Throwable e) {
        try {
            if (thrown.contains(e)) {
                call.passedThrough();
            }
        } catch (Throwable failure) {
            // 差し替えたとみなすだけで、例外はそのまま渡す。
        }
    }
}
