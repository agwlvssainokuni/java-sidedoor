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

import org.jspecify.annotations.Nullable;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * HTTP API の設定。
 *
 * @param enabled HTTP API を有効にするか
 * @param key 共有キー。項目がないときだけ、保護なしとする
 * @param header 共有キーを受け取るヘッダの名前
 */
@ConfigurationProperties("sidedoor.api")
public record SidedoorApiProperties(@DefaultValue("true") boolean enabled, @Nullable String key,
        @DefaultValue("X-Sidedoor-Api-Key") String header) {

    public SidedoorApiProperties {
        if (key != null && key.isBlank()) {
            throw new IllegalArgumentException("sidedoor.api.key が空です。保護しない場合は、項目自体を設定しないでください");
        }
        if (header.isBlank()) {
            throw new IllegalArgumentException("sidedoor.api.header が空です");
        }
    }

    /** 共有キーをログに出さない。 */
    @Override
    public String toString() {
        return "SidedoorApiProperties[enabled=%s, key=%s, header=%s]".formatted(enabled, key == null ? null : "***",
                header);
    }
}
