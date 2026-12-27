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
import java.io.InputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Function;

import com.sun.net.httpserver.HttpServer;

import tools.jackson.databind.JsonNode;

/** API の偽サーバ。要求を記録し、与えた関数で応答する。 */
final class FakeServer implements AutoCloseable {

    record Req(String method, String uri, Map<String, List<String>> headers, String body) {
        String header(String name) {
            List<String> v = headers.get(name);
            return v == null ? null : v.get(0);
        }
    }

    record Res(int status, String contentType, String body, Map<String, String> headers) {
        static Res json(int status, String body) {
            return new Res(status, "application/json", body, Map.of());
        }

        static Res json(int status, JsonNode body) {
            return json(status, body.toString());
        }
    }

    /** 応答の見本。本物の応答と同じことは、core のテスト(ApiSampleTest)で確かめる。 */
    static JsonNode sample(String name) throws IOException {
        try (InputStream in = FakeServer.class.getResourceAsStream("/api/" + name + ".json")) {
            return Json.MAPPER.readTree(Objects.requireNonNull(in, name));
        }
    }

    final List<Req> requests = new CopyOnWriteArrayList<>();
    private final HttpServer server;

    FakeServer(Function<Req, Res> responder) throws IOException {
        server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.createContext("/", ex -> {
            String body = new String(ex.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            Req req = new Req(ex.getRequestMethod(), ex.getRequestURI().getRawPath()
                    + (ex.getRequestURI().getRawQuery() == null ? "" : "?" + ex.getRequestURI().getRawQuery()),
                    Map.copyOf(ex.getRequestHeaders()), body);
            requests.add(req);
            Res res = responder.apply(req);
            byte[] bytes = res.body().getBytes(StandardCharsets.UTF_8);
            ex.getResponseHeaders().set("Content-Type", res.contentType());
            res.headers().forEach((k, v) -> ex.getResponseHeaders().set(k, v));
            ex.sendResponseHeaders(res.status(), bytes.length == 0 ? -1 : bytes.length);
            if (bytes.length > 0) {
                ex.getResponseBody().write(bytes);
            }
            ex.close();
        });
        server.start();
    }

    /** 応答の見本を、いつも返すサーバ。 */
    static FakeServer serving(int status, String sample) throws IOException {
        Res response = Res.json(status, sample(sample));
        return new FakeServer(_ -> response);
    }

    String url() {
        return "http://127.0.0.1:" + server.getAddress().getPort();
    }

    @Override
    public void close() {
        server.stop(0);
    }
}
