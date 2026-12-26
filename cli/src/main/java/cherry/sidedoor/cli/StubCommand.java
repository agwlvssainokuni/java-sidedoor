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
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.jspecify.annotations.Nullable;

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
        if (!f.name().isEmpty()) {
            q.put("name", f.name());
        }
        return q;
    }

    private static List<String> script(JsonNode body) {
        String s = Json.str(body, "script");
        return s == null ? List.of() : List.of("script: " + s);
    }

    @Command(name = "put", description = "ファイルごとにスタブを登録する")
    static final class Put extends FileCommand {
        @Override
        Api.Reply send(Api api, ScriptFile file) throws IOException {
            ObjectNode body = Json.MAPPER.createObjectNode();
            body.put("script", ScriptFile.read(file.path()));
            return api.call("PUT", "/stub", target(file), Json.MAPPER.writeValueAsString(body));
        }

        @Override
        List<String> successDetails(JsonNode body) {
            return script(body);
        }
    }

    @Command(name = "remove", description = "ファイルに対応するスタブを解除する(未登録でも成功)")
    static final class Remove extends FileCommand {
        @Override
        Api.Reply send(Api api, ScriptFile file) {
            return api.call("DELETE", "/stub", target(file), null);
        }

        @Override
        List<String> successDetails(JsonNode body) {
            return List.of("removed: " + body.get("removed"));
        }
    }

    @Command(name = "show", description = "ファイルに対応するスタブの登録内容を表示する")
    static final class Show extends FileCommand {
        @Override
        Api.Reply send(Api api, ScriptFile file) {
            return api.call("GET", "/stub", target(file), null);
        }

        @Override
        List<String> successDetails(JsonNode body) {
            return script(body);
        }
    }

    /** list と clear に共通。 */
    abstract static class Bulk extends SingleCommand {
        @Option(names = "--class", paramLabel = "NAME", description = "登録時のクラス名で絞り込む")
        @Nullable String className;

        @Override
        String path() {
            return "/stubs";
        }

        @Override
        Map<String, String> query() {
            Map<String, String> query = new LinkedHashMap<>();
            if (className != null) {
                query.put("className", className);
            }
            return query;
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
                    String name = Json.str(s, "name");
                    lines.add(Json.str(s, "className") + "#" + Json.str(s, "method") + (name == null ? "" : "@" + name));
                    lines.add("  runs=%s replaced=%s failed=%s skipped=%s".formatted(s.get("runs"), s.get("replaced"),
                            s.get("failed"), s.get("skipped")));
                    String failure = Json.str(s, "failure");
                    if (failure != null) {
                        lines.add(Render.indent("failure: " + failure, "  "));
                    }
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
