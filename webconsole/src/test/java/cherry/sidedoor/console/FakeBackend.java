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

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;

/** 偽の対象アプリ。受けた要求を記録し、パスの末尾で振る舞いを変える。 */
final class FakeBackend implements AutoCloseable {

    record Received(String method, String rawUri, Map<String, List<String>> headers, String body) {
        String header(String name) {
            List<String> v = headers.get(name);
            return v == null ? null : v.get(0);
        }
    }

    /** /binary が返す本文。すべてのバイト値を2周と、ZIP の先頭を含み、UTF-8 としては読めない。 */
    static final byte[] BINARY = new byte[512 + 4];

    static {
        BINARY[0] = 'P';
        BINARY[1] = 'K';
        BINARY[2] = 3;
        BINARY[3] = 4;
        for (int i = 0; i < 512; i++) {
            BINARY[4 + i] = (byte) i;
        }
    }

    final HttpServer server;
    final List<Received> received = new CopyOnWriteArrayList<>();

    FakeBackend() throws IOException {
        server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.createContext("/", this::handle);
        // 遅い応答が他の要求を塞がないようにする。
        server.setExecutor(java.util.concurrent.Executors.newCachedThreadPool());
        server.start();
    }

    int port() {
        return server.getAddress().getPort();
    }

    Received last() {
        return received.get(received.size() - 1);
    }

    private void handle(HttpExchange ex) throws IOException {
        String body = new String(ex.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
        String uri = ex.getRequestURI().getRawPath() + (ex.getRequestURI().getRawQuery() == null ? "" : "?" + ex.getRequestURI().getRawQuery());
        Map<String, List<String>> headers = new java.util.TreeMap<>(String.CASE_INSENSITIVE_ORDER);
        headers.putAll(ex.getRequestHeaders());
        received.add(new Received(ex.getRequestMethod(), uri, headers, body));
        String path = ex.getRequestURI().getRawPath();
        try {
            if (path.endsWith("/slow")) {
                Thread.sleep(3000);
            } else if (path.endsWith("/unauth")) {
                reply(ex, 401, "text/plain", "no");
                return;
            } else if (path.endsWith("/badkey")) {
                reply(ex, 401, "application/json", "{\"code\":\"UNAUTHORIZED\",\"message\":\"no\"}");
                return;
            } else if (path.endsWith("/notfound")) {
                reply(ex, 404, "application/json;charset=UTF-8", "{\"code\":\"CLASS_NOT_FOUND\"}");
                return;
            } else if (path.endsWith("/binary")) {
                ex.getResponseHeaders().add("Content-Type", "application/zip");
                ex.getResponseHeaders().add("Content-Disposition", "attachment; filename=\"sidedoor-stubs.zip\"");
                ex.sendResponseHeaders(200, BINARY.length);
                try (OutputStream os = ex.getResponseBody()) {
                    os.write(BINARY);
                }
                return;
            } else if (path.endsWith("/redirect")) {
                ex.getResponseHeaders().add("Location", "/sidedoor/v1/echo");
                ex.getResponseHeaders().add("Set-Cookie", "a=b");
                reply(ex, 302, "text/plain", "moved");
                return;
            } else if (path.endsWith("/stall")) {
                // ヘッダと本文の一部を送ってから止まる。
                ex.getResponseHeaders().add("Content-Type", "application/json");
                ex.sendResponseHeaders(200, 100);
                ex.getResponseBody().write("{\"a\":".getBytes(StandardCharsets.UTF_8));
                ex.getResponseBody().flush();
                Thread.sleep(5000);
                ex.close();
                return;
            } else if (path.endsWith("/cut")) {
                // 長さを偽って途中で切る。
                ex.getResponseHeaders().add("Content-Type", "application/json");
                ex.sendResponseHeaders(200, 100);
                ex.getResponseBody().write("{\"a\":".getBytes(StandardCharsets.UTF_8));
                ex.getResponseBody().flush();
                ex.close();
                return;
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return;
        }
        reply(ex, 200, "application/json;charset=UTF-8", "{\"ok\":true,\"echo\":" + body.length() + "}");
    }

    private static void reply(HttpExchange ex, int status, String type, String body) throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        ex.getResponseHeaders().add("Content-Type", type);
        ex.sendResponseHeaders(status, bytes.length == 0 ? -1 : bytes.length);
        try (OutputStream os = ex.getResponseBody()) {
            os.write(bytes);
        }
    }

    @Override
    public void close() {
        server.stop(0);
        ((java.util.concurrent.ExecutorService) server.getExecutor()).shutdownNow();
    }
}
