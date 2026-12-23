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

package cherry.sidedoor.integration;

import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpRequest.BodyPublishers;
import java.net.http.HttpResponse;
import java.net.http.HttpResponse.BodyHandlers;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import org.jspecify.annotations.Nullable;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** 対象アプリへの HTTP クライアント。CLI や Web コンソールと同じく、{@code Accept: application/json} を送る。 */
final class ApiClient {

    private static final JsonMapper MAPPER = JsonMapper.builder().build();

    private static final HttpClient CLIENT = HttpClient.newHttpClient();

    /** 対象アプリが応答しなくなっても、テストが止まったままにならないようにする。 */
    private static final Duration TIMEOUT = Duration.ofMinutes(1);

    private final String baseUrl;

    private final List<String> headers;

    record Response(int status, Map<String, List<String>> headers, String body) {

        JsonNode json() {
            return MAPPER.readTree(body);
        }

        String text(String pointer) {
            return json().at(pointer).asString();
        }
    }

    /** @param headers すべての要求に付けるヘッダの名前と値を交互に並べたもの */
    ApiClient(int port, String... headers) {
        this.baseUrl = "http://localhost:" + port;
        this.headers = List.of(headers);
    }

    Response get(String path) {
        return send("GET", path, null);
    }

    Response invoke(Class<?> type, String method, @Nullable String script) {
        return invoke(type.getName(), method, script);
    }

    Response invoke(String className, String method, @Nullable String script) {
        Map<String, @Nullable String> body = new LinkedHashMap<>();
        body.put("className", className);
        body.put("method", method);
        body.put("script", script);
        return send("POST", "/sidedoor/v1/invocations", MAPPER.writeValueAsString(body));
    }

    Response putStub(Class<?> type, String method, String script) {
        return putStub(type.getName(), method, script);
    }

    Response putStub(String className, String method, String script) {
        return send("PUT", query("/sidedoor/v1/stub", "className", className, "method", method),
                MAPPER.writeValueAsString(Map.of("script", script)));
    }

    Response clearStubs() {
        return send("DELETE", "/sidedoor/v1/stubs", null);
    }

    /** @param query 名前と値を交互に並べたもの */
    static String query(String path, String... query) {
        List<String> pairs = new ArrayList<>();
        for (int i = 0; i < query.length; i += 2) {
            pairs.add(query[i] + "=" + URLEncoder.encode(query[i + 1], StandardCharsets.UTF_8));
        }
        return path + "?" + String.join("&", pairs);
    }

    Response send(String method, String path, @Nullable String json, String... additionalHeaders) {
        HttpRequest.Builder request = HttpRequest.newBuilder(URI.create(baseUrl + path))
                .method(method, json == null ? BodyPublishers.noBody() : BodyPublishers.ofString(json))
                .setHeader("Accept", "application/json");
        if (json != null) {
            request.setHeader("Content-Type", "application/json");
        }
        List<String> all = new ArrayList<>(headers);
        all.addAll(List.of(additionalHeaders));
        for (int i = 0; i < all.size(); i += 2) {
            request.setHeader(all.get(i), all.get(i + 1));
        }
        CompletableFuture<HttpResponse<String>> future = CLIENT.sendAsync(request.build(),
                BodyHandlers.ofString(StandardCharsets.UTF_8));
        try {
            // HttpRequest の timeout は応答のヘッダを受け取るまでしか効かないので、全体に期限をかける。
            HttpResponse<String> response = future.get(TIMEOUT.toSeconds(), TimeUnit.SECONDS);
            return new Response(response.statusCode(), response.headers().map(), response.body());
        } catch (TimeoutException e) {
            future.cancel(true);
            throw new AssertionError("応答がありません: " + method + " " + baseUrl + path, e);
        } catch (ExecutionException e) {
            throw new IllegalStateException("要求に失敗しました: " + method + " " + baseUrl + path, e.getCause());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }
}
