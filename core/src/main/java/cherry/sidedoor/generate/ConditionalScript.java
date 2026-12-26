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

/** 記録から作る、条件付きのスクリプトの形。引数で分ける関数と、その呼出しを書く。 */
final class ConditionalScript {

    /** 引数で分ける文の字下げ。 */
    static final int INDENT = 2;

    /** 条件の途中で改行した行の字下げ。 */
    static final int CONTINUATION = 6;

    private ConditionalScript() {
    }

    /** 引数で分ける文。 */
    static String branch(String condition, String statement) {
        return "  if (%s) %s\n".formatted(condition, statement);
    }

    /** {@link #branch} の文から作る。どれにも当てはまらない引数では、次のスタブか元の処理へ進む。 */
    static String of(List<String> branches) {
        return "const recorded = () => {\n" + String.join("", branches)
                + "  return proceed()  // 記録にない引数では、次のスタブか元の処理へ進む\n}\nrecorded()";
    }
}
