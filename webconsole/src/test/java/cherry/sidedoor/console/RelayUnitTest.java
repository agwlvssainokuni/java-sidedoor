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

import static org.assertj.core.api.Assertions.assertThat;

import java.net.ConnectException;
import java.net.http.HttpClient;
import java.net.http.HttpConnectTimeoutException;
import java.net.http.HttpTimeoutException;
import java.io.IOException;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import tools.jackson.databind.json.JsonMapper;

/** 実環境では再現しにくい失敗の振り分け。 */
class RelayUnitTest {

    private final ConsoleProperties console = new ConsoleProperties("http://localhost:1", java.time.Duration.ofSeconds(1),
            java.time.Duration.ofSeconds(1), java.util.List.of());

    private RelayController controller(HttpClient client) {
        return new RelayController(client, console, new ApiProperties("X-Sidedoor-Api-Key", null), JsonMapper.builder().build());
    }

    /** 指定した例外を投げる HttpClient。 */
    private static HttpClient failing(Throwable e) {
        return new HttpClient() {
            @Override public java.util.Optional<java.net.CookieHandler> cookieHandler() { return java.util.Optional.empty(); }
            @Override public java.util.Optional<java.time.Duration> connectTimeout() { return java.util.Optional.empty(); }
            @Override public Redirect followRedirects() { return Redirect.NEVER; }
            @Override public java.util.Optional<java.net.ProxySelector> proxy() { return java.util.Optional.empty(); }
            @Override public javax.net.ssl.SSLContext sslContext() { return null; }
            @Override public javax.net.ssl.SSLParameters sslParameters() { return null; }
            @Override public java.util.Optional<java.net.Authenticator> authenticator() { return java.util.Optional.empty(); }
            @Override public Version version() { return Version.HTTP_1_1; }
            @Override public java.util.Optional<java.util.concurrent.Executor> executor() { return java.util.Optional.empty(); }
            @Override
            public <T> java.net.http.HttpResponse<T> send(java.net.http.HttpRequest r, java.net.http.HttpResponse.BodyHandler<T> h) {
                throw new UnsupportedOperationException();
            }
            @Override
            public <T> java.util.concurrent.CompletableFuture<java.net.http.HttpResponse<T>> sendAsync(
                    java.net.http.HttpRequest r, java.net.http.HttpResponse.BodyHandler<T> h) {
                // 割込みは完了しない future で表し、呼び出し側が待っている間に割り込まれた状況にする。
                return e instanceof InterruptedException
                        ? new java.util.concurrent.CompletableFuture<>() : java.util.concurrent.CompletableFuture.failedFuture(e);
            }
            @Override
            public <T> java.util.concurrent.CompletableFuture<java.net.http.HttpResponse<T>> sendAsync(
                    java.net.http.HttpRequest r, java.net.http.HttpResponse.BodyHandler<T> h,
                    java.net.http.HttpResponse.PushPromiseHandler<T> p) {
                throw new UnsupportedOperationException();
            }
        };
    }

    private MockHttpServletResponse run(Throwable e) throws Exception {
        var req = new MockHttpServletRequest("GET", "/sidedoor/v1/x");
        var res = new MockHttpServletResponse();
        if (e instanceof InterruptedException) {
            Thread.currentThread().interrupt();
        }
        controller(failing(e)).relay(req, res);
        return res;
    }

    @Test
    void 接続の時間切れは接続失敗として502() throws Exception {
        // HttpConnectTimeoutException は HttpTimeoutException のサブクラス。504 にしてはならない。
        assertThat(new HttpConnectTimeoutException("x")).isInstanceOf(HttpTimeoutException.class);
        var res = run(new HttpConnectTimeoutException("x"));
        assertThat(res.getStatus()).isEqualTo(502);
        assertThat(res.getContentAsString()).contains("BACKEND_UNAVAILABLE");
    }

    @Test
    void 応答待ちの時間切れは504() throws Exception {
        var res = run(new HttpTimeoutException("x"));
        assertThat(res.getStatus()).isEqualTo(504);
        assertThat(res.getContentAsString()).contains("BACKEND_TIMEOUT");
    }

    @Test
    void 接続拒否と原因に接続失敗を持つ例外は502() throws Exception {
        assertThat(run(new ConnectException()).getStatus()).isEqualTo(502);
        var res = run(new IOException("wrap", new ConnectException()));
        assertThat(res.getStatus()).isEqualTo(502);
        assertThat(res.getContentAsString()).contains("BACKEND_UNAVAILABLE");
        assertThat(run(new IOException("EOF")).getStatus()).isEqualTo(502);
    }

    @Test
    void 実行時例外は502で割込みではない() throws Exception {
        // 本文の読み込みで起きた UncheckedIOException など、IOException でない原因。
        var res = run(new java.io.UncheckedIOException(new IOException("x")));
        assertThat(res.getStatus()).isEqualTo(502);
        var res2 = run(new IllegalStateException("x"));
        assertThat(res2.getStatus()).isEqualTo(502);
    }

    @Test
    void 割込みは割込み状態を戻して502() throws Exception {
        try {
            var res = run(new InterruptedException());
            assertThat(res.getStatus()).isEqualTo(502);
            assertThat(Thread.currentThread().isInterrupted()).isTrue();
        } finally {
            Thread.interrupted();
        }
    }
}
