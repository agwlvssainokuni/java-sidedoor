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

import java.util.Objects;

import org.jspecify.annotations.Nullable;

import com.fasterxml.jackson.annotation.JsonInclude;

import cherry.sidedoor.invoke.InvocationResult;
import tools.jackson.databind.util.RawValue;

/** 呼出しの応答。 */
sealed interface InvocationView {

    Outcome outcome();

    enum Outcome {
        RETURNED, THREW
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    record Returned(Outcome outcome, String className, String method, @Nullable String type,
            @JsonInclude(JsonInclude.Include.ALWAYS) @Nullable RawValue value, String text,
            @Nullable ExceptionView serializationError) implements InvocationView {
    }

    record Threw(Outcome outcome, String className, String method, ExceptionView exception) implements InvocationView {
    }

    static InvocationView of(InvocationResult result, ApiJson json) {
        if (result.thrown() != null) {
            return new Threw(Outcome.THREW, result.className(), result.method(), ExceptionView.of(result.thrown()));
        }
        Object value = result.value();
        String type = value == null ? null : value.getClass().getTypeName();
        try {
            // 直列化は1度だけ行い、整形した文字列をそのまま value にも使う。
            String text = json.formatPretty(value);
            return new Returned(Outcome.RETURNED, result.className(), result.method(), type, new RawValue(text), text,
                    null);
        } catch (Exception | StackOverflowError | LinkageError | AssertionError e) {
            return new Returned(Outcome.RETURNED, result.className(), result.method(), type, null, toString(value),
                    ExceptionView.of(e));
        }
    }

    private static String toString(@Nullable Object value) {
        try {
            return String.valueOf(value);
        } catch (Exception | StackOverflowError | LinkageError | AssertionError e) {
            // null の文字列化は失敗しないので、ここでは null にならない。
            return Objects.requireNonNull(value).getClass().getName() + "@" + Integer.toHexString(System.identityHashCode(value));
        }
    }
}
