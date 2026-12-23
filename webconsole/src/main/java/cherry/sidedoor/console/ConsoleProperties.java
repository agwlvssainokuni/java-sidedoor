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
import java.time.Duration;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Web コンソールの設定。不正な値は起動時の設定エラーにする。
 *
 * @param backendUrl 対象アプリの URL(コンテキストパスを含めてよい)
 * @param connectTimeout 接続の時間切れ
 * @param readTimeout 応答待ちの時間切れ
 * @param users Basic 認証の利用者。空なら認証しない
 */
@ConfigurationProperties("sidedoor.console")
public record ConsoleProperties(
        @DefaultValue("http://localhost:8080") String backendUrl,
        @DefaultValue("5s") Duration connectTimeout,
        @DefaultValue("5m") Duration readTimeout,
        List<User> users) {

    public record User(String username, String password) {

        public User {
            if (username == null || username.isBlank()) {
                throw new IllegalArgumentException("sidedoor.console.users の username が空です");
            }
            if (password == null || password.isBlank()) {
                throw new IllegalArgumentException("sidedoor.console.users の password が空です(username=" + username + ")");
            }
        }

        @Override
        public String toString() {
            return "User[username=" + username + "]";
        }
    }

    public ConsoleProperties {
        // 値に資格情報が含まれうるため、エラーに URL を出さない(URI の例外のメッセージにも入力が含まれる)。
        String problem = "sidedoor.console.backend-url は http:// か https:// で始まる URL"
                + "(ユーザー情報・クエリ・フラグメントなし、ポートは 1〜65535)にしてください";
        URI uri;
        try {
            uri = URI.create(backendUrl == null ? "" : backendUrl.trim());
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException(problem);
        }
        String scheme = uri.getScheme();
        if (scheme == null || !(scheme.equalsIgnoreCase("http") || scheme.equalsIgnoreCase("https"))
                || uri.getRawAuthority() == null || uri.getHost() == null
                || uri.getRawUserInfo() != null || uri.getPort() > 65535 || uri.getPort() == 0
                || uri.getRawQuery() != null || uri.getRawFragment() != null) {
            throw new IllegalArgumentException(problem);
        }
        backendUrl = uri.toString();
        if (connectTimeout.isZero() || connectTimeout.isNegative() || readTimeout.isZero() || readTimeout.isNegative()) {
            throw new IllegalArgumentException("sidedoor.console の時間切れは正の値にしてください");
        }
        users = users == null ? List.of() : List.copyOf(users);
        Set<String> names = new HashSet<>();
        for (User u : users) {
            if (!names.add(u.username())) {
                throw new IllegalArgumentException("sidedoor.console.users の username が重複しています: " + u.username());
            }
        }
    }

    /** 中継先の接頭辞(スキームと権限部 + コンテキストパス。末尾のスラッシュなし)。 */
    String backendBase() {
        URI uri = URI.create(backendUrl);
        String path = uri.getRawPath() == null ? "" : uri.getRawPath();
        while (path.endsWith("/")) {
            path = path.substring(0, path.length() - 1);
        }
        return uri.getScheme() + "://" + uri.getRawAuthority() + path;
    }
}
