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
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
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

    /**
     * スタブの対象。
     *
     * @param method メソッドの指定。応答から得たものは正規の表記なので、ファイル名の書き方によらず比べられる
     * @param name 同じメソッドのほかのスタブと区別する名前。なければ空文字
     */
    record Target(String className, String method, String name) {

        static Target of(ScriptFile file) {
            return new Target(file.className(), file.method(), file.name());
        }

        /** @param stub 応答の中のスタブ */
        static Target of(JsonNode stub) {
            return new Target(stub.path("className").asString(), stub.path("method").asString(),
                    stub.path("name").asString());
        }

        Map<String, String> query() {
            Map<String, String> q = new LinkedHashMap<>();
            q.put("className", className);
            q.put("method", method);
            if (!name.isEmpty()) {
                q.put("name", name);
            }
            return q;
        }

        @Override
        public String toString() {
            return className + "#" + method + (name.isEmpty() ? "" : "@" + name);
        }
    }

    /** 成功の詳細。効かない見込みがあれば、その理由を、スクリプトの前に付ける。 */
    private static List<String> details(JsonNode body) {
        List<String> lines = new ArrayList<>();
        String ineffective = Json.str(body, "ineffective");
        if (ineffective != null) {
            lines.add("ineffective: " + ineffective);
        }
        String s = Json.str(body, "script");
        if (s != null) {
            lines.add("script: " + s);
        }
        return lines;
    }

    @Command(name = "put", description = "ファイルごとにスタブを登録する")
    static final class Put extends FileCommand {

        @Option(names = "--replace", description = "すべて登録できたら、ファイルにないスタブを、対象アプリからすべて外す")
        boolean replace;

        /** この回に登録したスタブと、そのファイル。 */
        private final Map<Target, Path> registered = new HashMap<>();

        @Override
        Api.Reply send(Api api, ScriptFile file) throws IOException {
            ObjectNode body = Json.MAPPER.createObjectNode();
            body.put("script", ScriptFile.read(file.path()));
            return api.call("PUT", "/stub", Target.of(file).query(), Json.MAPPER.writeValueAsString(body));
        }

        /** 同じスタブを指すファイルがほかにあると、片方が効かないので、失敗にする。 */
        @Override
        @Nullable String problem(ScriptFile file, JsonNode body) {
            Path replaced = registered.put(Target.of(body), file.path());
            // DIR の指定が重なっていて、同じファイルを2度登録したのなら、失われたものはない。
            return replaced == null || normalize(replaced).equals(normalize(file.path())) ? null
                    : replaced + " と同じスタブを指すので、置き換えました。どちらかを消してください";
        }

        private static Path normalize(Path path) {
            return path.toAbsolutePath().normalize();
        }

        @Override
        List<String> successDetails(JsonNode body) {
            return details(body);
        }

        @Override
        @Nullable Removal removeOthers(Api api, List<Result> results) {
            if (!replace) {
                return null;
            }
            if (results.isEmpty()) {
                // ディレクトリの指定を間違えたときに、全部を外さない。
                return new Removal(List.of(),
                        List.of("スクリプトファイルが1件もないので、スタブを外しませんでした。ディレクトリの指定を確かめてください"));
            }
            if (!results.stream().allMatch(Result::ok)) {
                return new Removal(List.of(), List.of("失敗したファイルがあるので、ほかのスタブを外しませんでした"));
            }
            Api.Reply list = api.call("GET", "/stubs", Map.of(), null);
            if (list.body() == null || !list.ok()) {
                return new Removal(List.of(),
                        List.of("登録済みのスタブを調べられないので、外しませんでした: " + Render.reason(list)));
            }
            List<Target> removed = new ArrayList<>();
            List<String> errors = new ArrayList<>();
            for (JsonNode stub : list.body().path("stubs")) {
                Target target = Target.of(stub);
                if (registered.containsKey(target)) {
                    continue;
                }
                Api.Reply reply = api.call("DELETE", "/stub", target.query(), null);
                if (reply.ok()) {
                    removed.add(target);
                } else {
                    errors.add(target + " を外せません: " + Render.reason(reply));
                }
            }
            return new Removal(removed, errors);
        }
    }

    @Command(name = "remove", description = "ファイルに対応するスタブを解除する(未登録でも成功)")
    static final class Remove extends FileCommand {
        @Override
        Api.Reply send(Api api, ScriptFile file) {
            return api.call("DELETE", "/stub", Target.of(file).query(), null);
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
            return api.call("GET", "/stub", Target.of(file).query(), null);
        }

        @Override
        List<String> successDetails(JsonNode body) {
            return details(body);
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
                    lines.add(Target.of(s).toString());
                    lines.add("  runs=%s replaced=%s failed=%s skipped=%s".formatted(s.get("runs"), s.get("replaced"),
                            s.get("failed"), s.get("skipped")));
                    String ineffective = Json.str(s, "ineffective");
                    if (ineffective != null) {
                        lines.add(Render.indent("ineffective: " + ineffective, "  "));
                    }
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
