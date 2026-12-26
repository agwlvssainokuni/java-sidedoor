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

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.net.ConnectException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpConnectTimeoutException;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.nio.charset.StandardCharsets;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.InvalidMediaTypeException;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;

/** {@code /sidedoor/**} を対象アプリへそのまま中継する。 */
@RestController
class RelayController {

    private static final Logger log = LoggerFactory.getLogger(RelayController.class);

    /** 本文を持ちうるメソッド。他サイトから単純な要求で送れるため、JSON 以外を断る(T-SEC-4)。 */
    private static final Set<String> BODY_METHODS = Set.of("POST", "PUT", "PATCH");

    private record ErrorBody(String code, String message) {
    }

    private final HttpClient client;
    private final String base;
    private final java.time.Duration readTimeout;
    private final ApiProperties api;
    private final JsonMapper mapper;

    RelayController(HttpClient client, ConsoleProperties console, ApiProperties api, JsonMapper mapper) {
        this.client = client;
        this.base = console.backendBase();
        this.readTimeout = console.readTimeout();
        this.api = api;
        this.mapper = mapper;
    }

    @RequestMapping("/sidedoor/**")
    void relay(HttpServletRequest request, HttpServletResponse response) throws IOException {
        String method = request.getMethod();
        if (BODY_METHODS.contains(method) && !isJson(request.getContentType())) {
            error(response, 415, "UNSUPPORTED_MEDIA_TYPE", "Content-Type は application/json にしてください");
            return;
        }

        // 復号済みのパスやパラメータではなく、受け取った生の文字列を使う(二重エンコードを避ける)。
        String path = request.getRequestURI().substring(request.getContextPath().length());
        String query = request.getQueryString();
        HttpRequest backendRequest;
        try {
            backendRequest = buildRequest(request, method, URI.create(base + path + (query == null ? "" : "?" + query)));
        } catch (IllegalArgumentException e) {
            error(response, 400, "INVALID_REQUEST", "中継できない要求です");
            return;
        }

        // HttpRequest#timeout はヘッダを受け取るまでしか効かない。本文を受け取り終えるまでの全体に期限をかける。
        CompletableFuture<HttpResponse<byte[]>> future = client.sendAsync(backendRequest, HttpResponse.BodyHandlers.ofByteArray());
        HttpResponse<byte[]> backend;
        try {
            backend = future.get(readTimeout.toNanos(), TimeUnit.NANOSECONDS);
        } catch (InterruptedException e) {
            future.cancel(true);
            Thread.currentThread().interrupt();
            error(response, 502, "BACKEND_UNAVAILABLE", "中継が中断されました");
            return;
        } catch (TimeoutException e) {
            future.cancel(true);
            log.warn("対象アプリの応答が時間内に完了しませんでした");
            error(response, 504, "BACKEND_TIMEOUT", "対象アプリの応答を待つ時間が切れました");
            return;
        } catch (ExecutionException e) {
            Throwable cause = e.getCause();
            fail(response, cause == null ? e : cause);
            return;
        }

        if (backend.statusCode() == 401) {
            // 利用者の認証失敗と区別する。共有キーの誤りのほか、対象アプリの Spring Security などが拒否したときもある。
            error(response, 502, "BACKEND_UNAUTHORIZED", isApiKeyError(backend.body())
                    ? "対象アプリが共有キーを受け付けませんでした。sidedoor.api.key を確認してください"
                    : "対象アプリの認証が要求を拒否しました。対象アプリのセキュリティの設定で /sidedoor/** を許可し、CSRF 保護の対象から外してください");
            return;
        }
        response.setStatus(backend.statusCode());
        response.setHeader("Cache-Control", "no-store");
        backend.headers().firstValue("Content-Type").ifPresent(v -> response.setHeader("Content-Type", v));
        if (backend.body().length > 0) {
            response.getOutputStream().write(backend.body());
        }
    }

    /** 401 が、対象アプリに組み込まれた API の応答か。 */
    private boolean isApiKeyError(byte[] body) {
        try {
            return "UNAUTHORIZED".equals(mapper.readTree(body).path("code").asString(""));
        } catch (JacksonException e) {
            return false;
        }
    }

    private HttpRequest buildRequest(HttpServletRequest request, String method, URI uri) throws IOException {
        long length = request.getContentLengthLong();
        HttpRequest.BodyPublisher body;
        if (length == 0 || (length < 0 && request.getHeader("Transfer-Encoding") == null)) {
            body = HttpRequest.BodyPublishers.noBody();
        } else if (length > 0) {
            body = HttpRequest.BodyPublishers.fromPublisher(
                    HttpRequest.BodyPublishers.ofInputStream(() -> inputStream(request)), length);
        } else {
            body = HttpRequest.BodyPublishers.ofInputStream(() -> inputStream(request));
        }
        HttpRequest.Builder builder = HttpRequest.newBuilder(uri).method(method, body);
        // 渡すのは Content-Type と Accept と共有キーだけ。Authorization や Cookie は渡さない。
        copy(request, builder, "Content-Type");
        copy(request, builder, "Accept");
        if (api.key() != null) {
            builder.setHeader(api.header(), api.key());
        }
        return builder.build();
    }

    private static java.io.InputStream inputStream(HttpServletRequest request) {
        try {
            return request.getInputStream();
        } catch (IOException e) {
            throw new java.io.UncheckedIOException(e);
        }
    }

    private static void copy(HttpServletRequest request, HttpRequest.Builder builder, String name) {
        String value = request.getHeader(name);
        if (value != null) {
            builder.setHeader(name, value);
        }
    }

    private static boolean isJson(@Nullable String contentType) {
        if (contentType == null) {
            return false;
        }
        try {
            MediaType type = MediaType.parseMediaType(contentType);
            return type.getType().equals("application") && type.getSubtype().equalsIgnoreCase("json");
        } catch (InvalidMediaTypeException e) {
            return false;
        }
    }

    /** 失敗の種類を 502/504 に振り分ける。 */
    private void fail(HttpServletResponse response, Throwable e) throws IOException {
        log.warn("対象アプリへの中継に失敗しました: {}", e.toString());
        for (Throwable t = e; t != null; t = t.getCause()) {
            // HttpConnectTimeoutException は HttpTimeoutException のサブクラスなので先に判定する。
            if (t instanceof HttpConnectTimeoutException || t instanceof ConnectException) {
                error(response, 502, "BACKEND_UNAVAILABLE", "対象アプリへ接続できません: " + base);
                return;
            }
            if (t instanceof HttpTimeoutException) {
                error(response, 504, "BACKEND_TIMEOUT", "対象アプリの応答を待つ時間が切れました");
                return;
            }
        }
        // 応答の途中での切断など。
        error(response, 502, "BACKEND_UNAVAILABLE", "対象アプリから応答を受け取れませんでした");
    }

    private void error(HttpServletResponse response, int status, String code, String message) throws IOException {
        response.setStatus(status);
        response.setHeader("Cache-Control", "no-store");
        response.setContentType("application/json;charset=UTF-8");
        response.getOutputStream().write(mapper.writeValueAsString(new ErrorBody(code, message)).getBytes(StandardCharsets.UTF_8));
    }
}
