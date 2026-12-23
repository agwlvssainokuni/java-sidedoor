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

package cherry.sidedoor.script;

import org.jspecify.annotations.Nullable;

/**
 * スクリプトの評価結果。
 *
 * @param value 最後の式の値を Java の値にしたもの
 * @param undefined 値がなかった(最上位が {@code undefined} だった)か。null の値とは区別する
 * @param original 値が、元の処理({@code proceed()})の返した値そのものか
 */
public record ScriptResult(@Nullable Object value, boolean undefined, boolean original) {

    public ScriptResult(@Nullable Object value, boolean undefined) {
        this(value, undefined, false);
    }
}
