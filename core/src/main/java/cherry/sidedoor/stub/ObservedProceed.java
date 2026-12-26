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

import cherry.sidedoor.script.OriginalCall;

/**
 * スタブのスクリプトの {@code proceed()} で動かすもの。次のスタブか、元の処理である。スタブが結果を差し替えたか、その結果をそのまま
 * 渡したかを調べる。
 */
final class ObservedProceed implements OriginalCall {

    private final OriginalCall original;

    /** 結果を差し替えたか。元の処理の結果をそのまま渡したと分かったら、false にする。 */
    private boolean replaced = true;

    /** 例外を投げずに戻ったことがあるか。 */
    private boolean returned;

    private final Set<Throwable> thrown = Collections.newSetFromMap(new IdentityHashMap<>());

    ObservedProceed(OriginalCall original) {
        this.original = original;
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
        replaced = false;
    }

    /** 戻り値のないメソッドのスタブが、正常に終わった。 */
    void finished() {
        replaced = !returned;
    }

    /** スタブが例外を投げる。 */
    void threw(Throwable e) {
        try {
            replaced = !thrown.contains(e);
        } catch (Throwable failure) {
            // 差し替えたとみなすだけで、例外はそのまま渡す。
        }
    }

    /** スタブが結果を差し替えたか。スクリプトの失敗は、差し替えたとみなす。 */
    boolean replaced() {
        return replaced;
    }
}
