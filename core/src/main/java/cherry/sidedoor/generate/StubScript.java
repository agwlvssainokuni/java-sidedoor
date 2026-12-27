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

/**
 * 記録した呼出しと同じ結果になる、スタブのスクリプト。
 *
 * @param conditional 記録と同じ引数のときだけ結果を返す形。条件を付けられなければ null
 * @param unconditional 引数によらず、いつも結果を返す形
 */
record StubScript(String className, String method, @Nullable Conditional conditional, Form unconditional) {

    /**
     * スクリプトと、その注意。
     *
     * @param notes 記録と同じにならない点と、そのままでは使えない理由。空なら、同じ結果になることを確かめてある
     */
    record Form(String script, List<String> notes) {
    }

    /**
     * 記録と同じ引数のときだけ結果を返す形。
     *
     * @param name 条件に使う引数の値から作った名前
     * @param warnings 登録する前に知らせること
     */
    record Conditional(String name, Form form, List<String> warnings) {
    }
}
