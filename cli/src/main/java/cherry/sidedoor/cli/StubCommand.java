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

    @Command(name = "put", description = "ファイルごとにスタブを登録する", footer = { "", FileCommand.LAYOUT, "", Put.CONTENT })
    static final class Put extends FileCommand {

        static final String CONTENT = """
                中身: 戻り値を書く(JavaScript)。最後の式の値が、戻り値の型へ変換される
                  arg0 === "A-001" ? {id: 1, name: "bob"} : proceed()
                  copy(proceed(), {quantity: 5})
                  throw new (Java.type("java.lang.IllegalStateException"))("異常系の確認")
                使える変数と関数:
                  arg0、arg1、…、args   元の引数。項目は、record なら arg0.id()、
                                        ほかは arg0.getId() と読む
                  proceed()             次のスタブか、なければ元の処理を動かし、
                                        その戻り値を返す
                  copy(値, {…})         一部の項目だけを変えた、新しいオブジェクトを作る
                  make("a.b.C", {…})    クラスを指定して、オブジェクトを作る
                  appctx                Spring の ApplicationContext
                条件に合わないときは、proceed() を返す。
                値がないまま終わると、void のメソッドでなければ、失敗になる""";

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

    @Command(name = "remove", description = "ファイルに対応するスタブを解除する(未登録でも成功)",
            footer = { "", FileCommand.LAYOUT })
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

    @Command(name = "show", description = "ファイルに対応するスタブの登録内容を表示する",
            footer = { "", FileCommand.LAYOUT })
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

        Bulk(String httpMethod) {
            super(httpMethod, "/stubs");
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
        ListStubs() {
            super("GET");
        }

        @Override
        List<String> textLines(JsonNode body) {
            List<String> lines = new ArrayList<>();
            JsonNode stubs = body.path("stubs");
            for (JsonNode s : stubs) {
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
            lines.add("total=" + stubs.size());
            return lines;
        }
    }

    @Command(name = "clear", description = "登録済みのスタブを一括解除する")
    static final class Clear extends Bulk {
        Clear() {
            super("DELETE");
        }

        @Override
        List<String> textLines(JsonNode body) {
            return List.of("removed=" + body.get("removed"));
        }
    }
}
