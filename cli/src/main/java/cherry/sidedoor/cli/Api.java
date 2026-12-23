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

import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Map;

import org.jspecify.annotations.Nullable;

import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;

/** API 呼出し。HTTP/1.1 固定、リダイレクトは追わない。応答待ちの上限は設けない(呼出しは長くかかりうる)。 */
final class Api implements AutoCloseable {

    private static final String BASE_PATH = "/sidedoor/v1";

    /**
     * 応答。{@code error} は応答が得られない、または JSON として扱えないときの説明。
     * {@code body} は JSON として読めた本文(HTTP エラーでも読めれば入る)。
     */
    record Reply(int status, @Nullable JsonNode body, @Nullable String error) {
        boolean isObject() {
            return error == null && body != null && body.isObject();
        }
    }

    private final Settings settings;
    private final HttpClient client = HttpClient.newBuilder()
            .version(HttpClient.Version.HTTP_1_1)
            .followRedirects(HttpClient.Redirect.NEVER)
            .connectTimeout(Duration.ofSeconds(10))
            .build();

    Api(Settings settings) {
        this.settings = settings;
    }

    Reply call(String method, String path, Map<String, String> query, @Nullable String jsonBody) {
        URI uri = URI.create(settings.baseUrl() + BASE_PATH + path + queryString(query));
        HttpRequest.Builder b = HttpRequest.newBuilder(uri);
        if (!hasHeader("Accept")) {
            b.header("Accept", "application/json");
        }
        if (jsonBody != null && !hasHeader("Content-Type")) {
            b.header("Content-Type", "application/json");
        }
        for (Settings.Header h : settings.headers()) {
            b.header(h.name(), h.value());
        }
        b.method(method, jsonBody == null ? HttpRequest.BodyPublishers.noBody()
                : HttpRequest.BodyPublishers.ofString(jsonBody, StandardCharsets.UTF_8));

        HttpResponse<byte[]> res;
        try {
            res = client.send(b.build(), HttpResponse.BodyHandlers.ofByteArray());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return new Reply(0, null, "中断されました");
        } catch (IOException e) {
            String detail = e.getMessage() == null ? e.getClass().getSimpleName()
                    : e.getClass().getSimpleName() + ": " + e.getMessage();
            return new Reply(0, null, "接続できません (" + settings.baseUrl() + "): " + detail);
        }

        int status = res.statusCode();
        if (status >= 300 && status < 400) {
            String location = res.headers().firstValue("Location").map(l -> " (Location: " + l + ")").orElse("");
            return new Reply(status, null, "HTTP " + status + ": リダイレクトは追いません" + location);
        }
        JsonNode node = null;
        try {
            node = Json.MAPPER.readTree(res.body());
        } catch (JacksonException e) {
            // 下で説明を作る
        }
        if (node != null && node.isObject()) {
            return new Reply(status, node, null);
        }
        String text = new String(res.body(), StandardCharsets.UTF_8).replaceAll("\\s+", " ").strip();
        if (text.length() > 200) {
            text = text.substring(0, 200) + "...";
        }
        String what = text.isEmpty() ? "応答本文が空です" : "応答が JSON オブジェクトではありません: " + text;
        return new Reply(status, null, "HTTP " + status + ": " + what);
    }

    private boolean hasHeader(String name) {
        return settings.headers().stream().anyMatch(h -> h.name().equalsIgnoreCase(name));
    }

    /** 空白は {@code +} でなく {@code %20} にする(URLEncoder が出す {@code +} は空白だけ)。 */
    static String queryString(Map<String, String> query) {
        if (query.isEmpty()) {
            return "";
        }
        StringBuilder sb = new StringBuilder("?");
        query.forEach((k, v) -> {
            if (sb.length() > 1) {
                sb.append('&');
            }
            sb.append(encode(k)).append('=').append(encode(v));
        });
        return sb.toString();
    }

    private static String encode(String s) {
        return URLEncoder.encode(s, StandardCharsets.UTF_8).replace("+", "%20");
    }

    @Override
    public void close() {
        client.close();
    }
}
