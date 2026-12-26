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

package cherry.sidedoor.autoconfigure;

import java.util.List;

import org.jspecify.annotations.Nullable;
import org.springframework.boot.context.properties.ConfigurationProperties;

import cherry.sidedoor.record.SecretMask;

/**
 * 呼出しの記録の設定。
 *
 * @param mask 値を隠す、引数や項目の名前。空なら、何も隠さない
 */
@ConfigurationProperties("sidedoor.recording")
public record SidedoorRecordingProperties(List<String> mask) {

    public SidedoorRecordingProperties(@Nullable List<String> mask) {
        this.mask = mask == null ? SecretMask.DEFAULT_NAMES : List.copyOf(mask);
    }
}
