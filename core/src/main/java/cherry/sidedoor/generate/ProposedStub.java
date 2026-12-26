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

/**
 * 記録した呼出しと同じ結果になる、スタブの案。名前は API の契約の一部。
 *
 * @param forms 選べる形。勧める順に並べる。1つ以上ある
 */
public record ProposedStub(String className, String method, List<Form> forms) {

    /** 結果をいつ返すか。 */
    public enum Kind {

        /** 登録済みのスクリプトに、新しい条件を書き足す。先に登録した分も効く。 */
        COMBINED,

        /** 条件に合う引数のときだけ返す。 */
        CONDITIONAL,

        /** いつも返す。 */
        UNCONDITIONAL
    }

    /**
     * スクリプトの形の1つ。
     *
     * @param notes 記録と同じにならない点。スクリプトのコメントにもある。空なら、同じ結果になることを確かめてある
     * @param warnings 登録する前に知らせること
     */
    public record Form(Kind form, String script, List<String> notes, List<String> warnings) {
    }
}
