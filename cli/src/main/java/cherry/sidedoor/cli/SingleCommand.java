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

import java.util.List;
import java.util.Map;

import org.jspecify.annotations.Nullable;

import tools.jackson.databind.JsonNode;

/** API を1回呼んで結果を出すコマンドの共通部分。失敗(HTTP エラー、接続エラー)は終了コード 1。 */
abstract class SingleCommand extends BaseCommand {

    private final String httpMethod;

    private final String path;

    private final @Nullable String jsonBody;

    SingleCommand(String httpMethod, String path) {
        this(httpMethod, path, null);
    }

    SingleCommand(String httpMethod, String path, @Nullable String jsonBody) {
        this.httpMethod = httpMethod;
        this.path = path;
        this.jsonBody = jsonBody;
    }

    /** 要求のクエリ。引数に誤りがあれば ParameterException を投げる(まだ API は呼ばない)。 */
    Map<String, String> query() {
        return Map.of();
    }

    abstract List<String> textLines(JsonNode body);

    @Override
    public Integer call() {
        Settings settings = settings();
        Map<String, String> query = query();
        Api.Reply reply;
        try (Api api = new Api(settings)) {
            reply = api.call(httpMethod, path, query, jsonBody);
        }
        JsonNode body = reply.body();
        if (body == null || !reply.ok()) {
            return fail(settings, reply);
        }
        if (settings.json()) {
            root().printJson(body);
        } else {
            textLines(body).forEach(root().out()::println);
        }
        return 0;
    }
}
