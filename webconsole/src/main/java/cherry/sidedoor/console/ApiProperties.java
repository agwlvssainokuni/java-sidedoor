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

package cherry.sidedoor.console;

import java.net.URI;
import org.jspecify.annotations.Nullable;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * 対象アプリの API の共有キー。
 *
 * @param header 共有キーを載せるヘッダ名
 * @param key 共有キー。未設定なら付けない。空白のみは設定エラー
 */
@ConfigurationProperties("sidedoor.api")
public record ApiProperties(@DefaultValue("X-Sidedoor-Api-Key") String header, @Nullable String key) {

    public ApiProperties {
        if (key != null && key.isBlank()) {
            throw new IllegalArgumentException("sidedoor.api.key が空白のみです。使わないなら未設定にしてください");
        }
        if (key != null && !key.chars().allMatch(c -> c >= 0x20 && c <= 0x7e)) {
            // 非 ASCII は HTTP ヘッダに載せる際に文字化け(`?` への置換)する。
            throw new IllegalArgumentException("sidedoor.api.key は ASCII の印字可能文字だけにしてください");
        }
        if (header.isBlank()) {
            throw new IllegalArgumentException("sidedoor.api.header が空です");
        }
        if (key != null) {
            // JDK の HttpClient が受け付けないヘッダ名・値は、要求時ではなく起動時に落とす。
            try {
                java.net.http.HttpRequest.newBuilder(URI.create("http://localhost/")).setHeader(header, key);
            } catch (IllegalArgumentException e) {
                // 共有キーを含みうるため、元の例外のメッセージは出さない。
                throw new IllegalArgumentException("sidedoor.api.header または sidedoor.api.key が不正です");
            }
        }
    }

    @Override
    public String toString() {
        return "ApiProperties[header=" + header + ", key=" + (key == null ? "(未設定)" : "(設定済み)") + "]";
    }
}
