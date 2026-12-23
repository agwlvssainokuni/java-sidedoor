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

package cherry.sidedoor.script;

import org.jspecify.annotations.Nullable;

/** スクリプトの構文エラー、評価中のエラー。 */
public class ScriptException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    private final @Nullable Throwable hostException;

    ScriptException(String message, @Nullable Throwable cause) {
        super(message, cause);
        this.hostException = null;
    }

    private ScriptException(Throwable hostException, String message) {
        super(message, hostException);
        this.hostException = hostException;
    }

    static ScriptException ofHostException(String message, Throwable hostException) {
        return new ScriptException(hostException, message);
    }

    /** スクリプトから Java の例外が投げられたときは、その例外。JavaScript のエラーのときは null。 */
    public @Nullable Throwable hostException() {
        return hostException;
    }
}
