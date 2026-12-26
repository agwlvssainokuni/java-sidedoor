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

import cherry.sidedoor.record.RecordComparison;

/**
 * 記録したリクエストを何度でも成功させる、スタブの組。名前は API の契約の一部。
 *
 * @param stubs メソッドごとに1つ。呼び出した順
 * @param unavailable スクリプトを作れなかった呼出し。呼び出した順
 */
public record ReplayPlan(List<Stub> stubs, List<Unavailable> unavailable) {

    /**
     * 組の中の1つのスタブ。
     *
     * @param call 元にした呼出しの、記録の中での位置
     * @param difference 失敗した記録との違い。違いがないか、比べていなければ null
     * @param recommended 登録を勧めるか
     * @param name 勧めるスタブの名前。名前なしを勧めるなら null
     */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Stub(int call, String className, String method, RecordComparison.@Nullable Kind difference,
            boolean recommended, @Nullable String name, ProposedStub.Kind form, String script, List<String> notes,
            List<String> warnings) {
    }

    /** スクリプトを作れなかった呼出し。 */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Unavailable(int call, String className, String method, RecordComparison.@Nullable Kind difference,
            String reason) {
    }
}
