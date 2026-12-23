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

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import picocli.CommandLine.Command;
import picocli.CommandLine.Option;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;

@Command(name = "stub", description = "スタブを操作する",
        subcommands = { StubCommand.Put.class, StubCommand.Remove.class, StubCommand.Show.class,
                StubCommand.ListStubs.class, StubCommand.Clear.class })
final class StubCommand {

    private static Map<String, String> target(ScriptFile f) {
        Map<String, String> q = new LinkedHashMap<>();
        q.put("className", f.className());
        q.put("method", f.method());
        return q;
    }

    private static boolean okObject(Api.Reply r) {
        return r.status() == 200 && r.isObject();
    }

    private static List<String> script(JsonNode body) {
        String s = Json.str(body, "script");
        return s == null ? List.of() : List.of("script: " + s);
    }

    @Command(name = "put", description = "ファイルごとにスタブを登録する")
    static final class Put extends FileCommand {
        @Override
        boolean readsContent() {
            return true;
        }

        @Override
        Api.Reply send(Api api, ScriptFile file, String content, String beanName) {
            ObjectNode body = Json.MAPPER.createObjectNode();
            body.put("script", content);
            return api.call("PUT", "/stub", target(file), Json.MAPPER.writeValueAsString(body));
        }

        @Override
        boolean succeeded(Api.Reply reply) {
            return okObject(reply);
        }

        @Override
        List<String> successDetails(JsonNode body) {
            return script(body);
        }
    }

    @Command(name = "remove", description = "ファイルに対応するスタブを解除する(未登録でも成功)")
    static final class Remove extends FileCommand {
        @Override
        boolean readsContent() {
            return false;
        }

        @Override
        Api.Reply send(Api api, ScriptFile file, String content, String beanName) {
            return api.call("DELETE", "/stub", target(file), null);
        }

        @Override
        boolean succeeded(Api.Reply reply) {
            return okObject(reply);
        }

        @Override
        List<String> successDetails(JsonNode body) {
            return List.of("removed: " + body.get("removed"));
        }
    }

    @Command(name = "show", description = "ファイルに対応するスタブの登録内容を表示する")
    static final class Show extends FileCommand {
        @Override
        boolean readsContent() {
            return false;
        }

        @Override
        Api.Reply send(Api api, ScriptFile file, String content, String beanName) {
            return api.call("GET", "/stub", target(file), null);
        }

        @Override
        boolean succeeded(Api.Reply reply) {
            return okObject(reply);
        }

        @Override
        List<String> successDetails(JsonNode body) {
            return script(body);
        }
    }

    /** list と clear に共通。失敗時は終了コード 1。 */
    abstract static class Bulk extends BaseCommand {
        @Option(names = "--class", paramLabel = "NAME", description = "登録時のクラス名で絞り込む")
        String className;

        abstract String httpMethod();

        abstract List<String> textLines(JsonNode body);

        @Override
        public Integer call() {
            Settings settings = settings();
            Map<String, String> query = new LinkedHashMap<>();
            if (className != null) {
                query.put("className", className);
            }
            Api.Reply reply;
            try (Api api = new Api(settings)) {
                reply = api.call(httpMethod(), "/stubs", query, null);
            }
            boolean ok = okObject(reply);
            if (settings.json()) {
                // 失敗しても標準出力は1つの JSON 文書にする。応答本文がなければ error だけの文書にする
                if (reply.body() != null) {
                    root().printJson(reply.body());
                } else {
                    root().printJson(Json.MAPPER.createObjectNode().put("error", reply.error()));
                }
            } else if (ok) {
                textLines(reply.body()).forEach(root().out()::println);
            }
            if (!ok) {
                root().err().println("エラー: " + String.join("\n  ", Render.failure(reply)).replaceFirst("^error: ", ""));
            }
            return ok ? 0 : 1;
        }
    }

    @Command(name = "list", description = "登録済みのスタブを一覧する")
    static final class ListStubs extends Bulk {
        @Override
        String httpMethod() {
            return "GET";
        }

        @Override
        List<String> textLines(JsonNode body) {
            List<String> lines = new ArrayList<>();
            JsonNode stubs = body.get("stubs");
            int n = 0;
            if (stubs != null && stubs.isArray()) {
                for (JsonNode s : stubs) {
                    n++;
                    lines.add(Json.str(s, "className") + "#" + Json.str(s, "method"));
                    String script = Json.str(s, "script");
                    if (script != null) {
                        lines.add(Render.indent(script, "  "));
                    }
                }
            }
            lines.add("total=" + n);
            return lines;
        }
    }

    @Command(name = "clear", description = "登録済みのスタブを一括解除する")
    static final class Clear extends Bulk {
        @Override
        String httpMethod() {
            return "DELETE";
        }

        @Override
        List<String> textLines(JsonNode body) {
            return List.of("removed=" + body.get("removed"));
        }
    }
}
