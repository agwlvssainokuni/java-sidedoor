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

import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Set;
import java.util.stream.Stream;

import org.jspecify.annotations.Nullable;

import com.fasterxml.jackson.annotation.JsonInclude;

/** 例外の表現。 */
@JsonInclude(JsonInclude.Include.NON_NULL)
record ExceptionView(String type, @Nullable String message, List<String> stackTrace, @Nullable ExceptionView cause) {

    /** 原因をたどる上限。JSON の入れ子の深さの制限を超えないようにする。 */
    private static final int MAX_DEPTH = 100;

    static ExceptionView of(Throwable e) {
        return of(e, Collections.newSetFromMap(new IdentityHashMap<>()));
    }

    private static ExceptionView of(Throwable e, Set<Throwable> visited) {
        visited.add(e);
        Throwable cause = e.getCause();
        return new ExceptionView(e.getClass().getName(), messageOf(e),
                Stream.of(e.getStackTrace()).map(StackTraceElement::toString).toList(),
                cause == null || visited.contains(cause) || visited.size() >= MAX_DEPTH ? null : of(cause, visited));
    }

    /** 例外のメッセージ。取得に失敗する例外があっても、応答を返せるようにする。 */
    static @Nullable String messageOf(Throwable e) {
        try {
            return e.getMessage();
        } catch (RuntimeException failure) {
            return "(メッセージを取得できません: " + failure.getClass().getName() + ")";
        }
    }
}
