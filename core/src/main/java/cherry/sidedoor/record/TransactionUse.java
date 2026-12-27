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
 * 呼出しとトランザクションの関わり。
 *
 * @param name 呼出しの時点で動いていたトランザクションの名前。なければ null
 * @param starts そのトランザクションを始めたメソッドの呼出しか
 * @param inside 始まった時点では動いていなかったトランザクションが、呼出しの中で始まったか。{@code TransactionTemplate} を
 *     使うメソッドなど
 * @param updatable 呼出しが始めたか、中で始まったトランザクションに、読み取り専用でないものがあるか
 * @param rolledBack 正常に戻ったが、その呼出しが始めたか、中で始まったトランザクションが、取消しになっていたか
 */
public record TransactionUse(@Nullable String name, boolean starts, boolean inside, boolean updatable,
        boolean rolledBack) {
}
