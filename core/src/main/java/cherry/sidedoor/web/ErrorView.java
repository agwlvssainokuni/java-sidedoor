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

package cherry.sidedoor.web;

import java.util.List;

import org.jspecify.annotations.Nullable;

import com.fasterxml.jackson.annotation.JsonInclude;

import cherry.sidedoor.ErrorCode;
import cherry.sidedoor.SidedoorException;
import cherry.sidedoor.value.ThrownException;

/** エラーの応答。 */
@JsonInclude(JsonInclude.Include.NON_NULL)
record ErrorView(ErrorCode code, String message, @Nullable List<String> candidates,
        @Nullable ExceptionView exception) {

    static ErrorView of(SidedoorException e) {
        return new ErrorView(e.code(), String.valueOf(e.getMessage()), e.candidates().isEmpty() ? null : e.candidates(),
                e.getCause() == null ? null : ExceptionView.of(e.getCause()));
    }

    static ErrorView ofUnexpected(Throwable e) {
        return new ErrorView(ErrorCode.INTERNAL_ERROR,
                "想定外の例外が発生しました: %s: %s".formatted(e.getClass().getName(), ThrownException.messageOf(e)), null,
                ExceptionView.of(e));
    }
}
