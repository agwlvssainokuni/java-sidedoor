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

package cherry.sidedoor.generate;

import java.util.List;

import org.jspecify.annotations.Nullable;

import com.fasterxml.jackson.annotation.JsonInclude;

/**
 * 記録した呼出しと同じ結果になる、スタブの案。名前は API の契約の一部。
 *
 * @param forms 選べる形。勧める順に並べる。1つ以上ある
 */
public record ProposedStub(String className, String method, List<Form> forms) {

    /** 結果をいつ返すか。 */
    public enum Kind {

        /** 条件に合う引数のときだけ返し、ほかの引数では {@code proceed()} で次へ進む。 */
        CONDITIONAL,

        /** いつも返す。 */
        UNCONDITIONAL
    }

    /**
     * スクリプトの形の1つ。
     *
     * @param name 勧めるスタブの名前。名前なしを勧めるなら null
     * @param notes 記録と同じにならない点。スクリプトのコメントにもある。空なら、同じ結果になることを確かめてある
     * @param warnings 登録する前に知らせること
     */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Form(Kind form, @Nullable String name, String script, List<String> notes, List<String> warnings) {
    }
}
