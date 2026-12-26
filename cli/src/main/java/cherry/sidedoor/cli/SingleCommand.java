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

    abstract String httpMethod();

    abstract String path();

    /** 要求のクエリ。引数に誤りがあれば ParameterException を投げる(まだ API は呼ばない)。 */
    Map<String, String> query() {
        return Map.of();
    }

    @Nullable String jsonBody() {
        return null;
    }

    abstract List<String> textLines(JsonNode body);

    @Override
    public Integer call() {
        Settings settings = settings();
        Map<String, String> query = query();
        Api.Reply reply;
        try (Api api = new Api(settings)) {
            reply = api.call(httpMethod(), path(), query, jsonBody());
        }
        boolean ok = reply.ok();
        JsonNode body = reply.body();
        if (settings.json()) {
            // 失敗しても標準出力は1つの JSON 文書にする。応答本文がなければ error だけの文書にする
            if (body != null) {
                root().printJson(body);
            } else {
                root().printJson(Json.MAPPER.createObjectNode().put("error", reply.error()));
            }
        } else if (body != null && ok) {
            textLines(body).forEach(root().out()::println);
        }
        if (!ok) {
            root().err().println("エラー: " + String.join("\n  ", Render.failure(reply)).replaceFirst("^error: ", ""));
        }
        return ok ? 0 : 1;
    }
}
