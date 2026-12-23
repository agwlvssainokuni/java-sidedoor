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

package cherry.sidedoor.cli;

import java.net.URI;
import java.net.URISyntaxException;
import java.net.http.HttpRequest;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Locale;
import java.util.function.Function;

import org.jspecify.annotations.Nullable;

/**
 * 共通オプションと環境変数から決まる接続設定。
 * 不正な指定は {@link IllegalArgumentException}(引数エラー)で知らせる。
 */
record Settings(String baseUrl, List<Header> headers, boolean json) {

    static final String DEFAULT_URL = "http://localhost:8080";
    static final String DEFAULT_API_HEADER = "X-Sidedoor-Api-Key";

    record Header(String name, String value) {
    }

    static Settings resolve(@Nullable String url, @Nullable String basicAuth, List<String> rawHeaders,
            @Nullable String format, Function<String, @Nullable String> env) {
        boolean json = parseFormat(format);

        String target = url;
        if (target == null) {
            String fromEnv = env.apply("SIDEDOOR_URL");
            target = fromEnv == null || fromEnv.isBlank() ? DEFAULT_URL : fromEnv;
        }
        String baseUrl = parseUrl(target);

        List<Header> headers = new ArrayList<>();
        if (basicAuth != null) {
            if (basicAuth.indexOf(':') < 0) {
                throw new IllegalArgumentException("--basic-auth は USER:PASS の形で指定してください");
            }
            String token = Base64.getEncoder().encodeToString(basicAuth.getBytes(StandardCharsets.UTF_8));
            headers.add(checked("Authorization", "Basic " + token, "--basic-auth"));
        }

        String key = env.apply("SIDEDOOR_API_KEY");
        if (key != null && !key.isEmpty()) {
            if (key.isBlank()) {
                throw new IllegalArgumentException("環境変数 SIDEDOOR_API_KEY が空白のみです");
            }
            String name = env.apply("SIDEDOOR_API_HEADER");
            name = name == null || name.isBlank() ? DEFAULT_API_HEADER : name.strip();
            headers.add(checked(name, key, "環境変数 SIDEDOOR_API_KEY"));
        }

        for (String raw : rawHeaders) {
            int colon = raw.indexOf(':');
            if (colon < 0) {
                throw new IllegalArgumentException("--header は \"NAME: VALUE\" の形で指定してください");
            }
            String name = raw.substring(0, colon).strip();
            if (name.isEmpty()) {
                throw new IllegalArgumentException("--header のヘッダ名が空です");
            }
            headers.add(checked(name, raw.substring(colon + 1).strip(), "--header"));
        }
        return new Settings(baseUrl, List.copyOf(headers), json);
    }

    private static boolean parseFormat(@Nullable String format) {
        if (format == null || format.equalsIgnoreCase("text")) {
            return false;
        }
        if (format.equalsIgnoreCase("json")) {
            return true;
        }
        throw new IllegalArgumentException("--format は text か json を指定してください: " + format);
    }

    /** 末尾のスラッシュを除いた、コンテキストパスまでの URL にする。 */
    private static String parseUrl(String text) {
        String s = text.strip();
        URI uri;
        try {
            uri = new URI(s);
        } catch (URISyntaxException e) {
            throw new IllegalArgumentException("URL が不正です: " + s);
        }
        String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase(Locale.ROOT);
        if (!scheme.equals("http") && !scheme.equals("https")) {
            throw new IllegalArgumentException("URL は http または https で指定してください: " + s);
        }
        if (uri.getHost() == null || uri.getHost().isEmpty()) {
            throw new IllegalArgumentException("URL にホストがありません: " + s);
        }
        if (uri.getRawUserInfo() != null) {
            throw new IllegalArgumentException("URL に認証情報は書けません(--basic-auth を使ってください)");
        }
        if (uri.getRawQuery() != null || uri.getRawFragment() != null) {
            throw new IllegalArgumentException("URL にクエリやフラグメントは書けません: " + s);
        }
        if (uri.getPort() > 65535) {
            throw new IllegalArgumentException("URL のポートが範囲外です: " + s);
        }
        String path = uri.getRawPath() == null ? "" : uri.getRawPath();
        int end = path.length();
        while (end > 0 && path.charAt(end - 1) == '/') {
            end--;
        }
        return scheme + "://" + uri.getRawAuthority() + path.substring(0, end);
    }

    /** HttpClient が受け付けない名前・値(Host など)を、送る前に引数エラーにする。値は出力しない。 */
    private static Header checked(String name, String value, String origin) {
        // 印字可能な ASCII(とタブ)だけを認める。それ以外は送信時に別の文字へ化ける
        if (!value.chars().allMatch(c -> c == '\t' || (c >= 0x20 && c < 0x7f))) {
            throw new IllegalArgumentException(origin + " のヘッダ \"" + name + "\" の値に ASCII の印字可能文字以外が含まれます");
        }
        try {
            HttpRequest.newBuilder(URI.create("http://localhost/")).header(name, value);
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException(origin + " のヘッダ \"" + name + "\" は使用できません(名前または値が不正)");
        }
        return new Header(name, value);
    }
}
