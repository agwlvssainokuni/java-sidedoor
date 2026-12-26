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

import org.jspecify.annotations.Nullable;

/**
 * 引数や戻り値の要約。
 *
 * @param text 短い文字列で表したもの
 * @param absent null・空・0・false のいずれかであること
 */
public record ValueSummary(String text, boolean absent) {

    private static final ValueSummary FAILED = new ValueSummary("(要約できません)", false);

    /** 値を要約する。値のクラスがどんなものでも、例外を投げない。 */
    static ValueSummary of(@Nullable Object value, SecretMask mask, SecretMask.Scope scope) {
        try {
            return new ValueSummary(SummaryWriter.summarize(value, mask, scope), isAbsent(value));
        } catch (Throwable e) {
            return FAILED;
        }
    }

    private static boolean isAbsent(@Nullable Object value) {
        try {
            return JdkValues.isAbsent(value);
        } catch (Throwable e) {
            // 要約と違い、理由は残さない。SummaryWriter が同じ理由で失敗し、そちらに残る。
            return false;
        }
    }
}
