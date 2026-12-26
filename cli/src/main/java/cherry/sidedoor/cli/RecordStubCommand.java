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
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import org.jspecify.annotations.Nullable;

import picocli.CommandLine.ArgGroup;
import picocli.CommandLine.Command;
import picocli.CommandLine.Mixin;
import picocli.CommandLine.Option;
import picocli.CommandLine.ParameterException;
import picocli.CommandLine.Parameters;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;

@Command(name = "stub", description = "成功した記録と同じ結果になる、スタブのファイルをまとめて作る(登録は stub put で行う)")
final class RecordStubCommand extends BaseCommand {

    /** 必須なので、picocli が実行前に必ず入れる。 */
    @SuppressWarnings("NullAway.Init")
    @Parameters(paramLabel = "DIR", description = "スクリプトファイルのルートのディレクトリ。なければ作る")
    Path dir;

    @Mixin
    final RecordCommand.Pair pair = new RecordCommand.Pair();

    /** 何から作るか。指定がなければ、失敗の原因と、その先の処理をまとめて作る。 */
    static final class Source {
        @Option(names = "--difference", paramLabel = "N", description = "まとめる代わりに、この違いの分だけを作る。record compare に [N] と出る番号")
        @Nullable Integer difference;

        @Option(names = "--rollback", description = "元の処理を動かし、更新だけを取り消すスタブを作る")
        boolean rollback;
    }

    @ArgGroup
    final Source source = new Source();

    @Option(names = "--always", description = "--difference と一緒に使い、引数によらず、いつも同じ結果を返す形にする")
    boolean always;

    @Option(names = "--force", description = "同じ名前のファイルがあれば、置き換える")
    boolean force;

    /**
     * 作るスタブ。
     *
     * @param target {@code className} と {@code method} を持つもの
     * @param name 同じメソッドのほかのスタブと区別する名前。なければ空文字
     * @param form {@code CONDITIONAL}(条件に合う引数のときだけ返す)、{@code UNCONDITIONAL}(いつも返す)、{@code ROLLBACK}(更新だけを取り消す)
     */
    private record Stub(JsonNode target, String name, String form, String script, List<String> warnings) {

        /** 応答の {@code notes} と {@code warnings} を、この順に知らせる。 */
        static Stub of(JsonNode target, JsonNode form) {
            return new Stub(target, form.path("name").asString(), form.path("form").asString(),
                    form.path("script").asString(), Stream.of("notes", "warnings")
                            .flatMap(field -> form.path(field).valueStream()).map(JsonNode::asString).toList());
        }

        /** 名前があれば、{@code @名前} を付ける。 */
        String named(String method) {
            return name.isEmpty() ? method : method + "@" + name;
        }
    }

    /**
     * 作るもの全体。
     *
     * @param unavailable 作れなかった呼出し。{@code className}、{@code method}、{@code reason} を持つ
     * @param warnings 全体について知らせること
     */
    private record Plan(List<Stub> stubs, List<JsonNode> unavailable, List<String> warnings) {
    }

    /** ファイルを作れない。 */
    private static final class UnavailableException extends Exception {

        private static final long serialVersionUID = 1L;

        /** 失敗した応答。応答によらない理由なら null。 */
        private final transient Api.@Nullable Reply reply;

        UnavailableException(String message) {
            super(message);
            this.reply = null;
        }

        UnavailableException(Api.Reply reply) {
            this.reply = reply;
        }
    }

    @Override
    public Integer call() {
        Settings settings = settings();
        Map<String, String> query = pair.query(spec.commandLine());
        if (always && source.difference == null) {
            throw new ParameterException(spec.commandLine(), "--always は、--difference と一緒に指定してください");
        }
        try (Api api = new Api(settings)) {
            JsonNode comparison = get(api, "/comparison", query);
            Plan plan = source.rollback ? rollback(comparison)
                    : source.difference == null ? replay(api, comparison) : aligned(api, comparison, source.difference);
            Map<Path, Stub> files = new LinkedHashMap<>();
            for (Stub stub : plan.stubs()) {
                files.put(file(api, stub), stub);
            }
            write(files);
            print(settings, comparison, plan, files);
            return 0;
        } catch (UnavailableException e) {
            return e.reply == null ? fail(settings, String.valueOf(e.getMessage())) : fail(settings, e.reply);
        }
    }

    private static JsonNode get(Api api, String path, Map<String, String> query) throws UnavailableException {
        Api.Reply reply = api.call("GET", path, query, null);
        if (reply.body() == null || !reply.ok()) {
            throw new UnavailableException(reply);
        }
        return reply.body();
    }

    private static Plan rollback(JsonNode comparison) throws UnavailableException {
        // 候補の呼出しを囲むものが、先頭にある。
        JsonNode point = comparison.path("rollbackPoints").path(0);
        if (point.isMissingNode()) {
            throw new UnavailableException("更新を取り消す場所がありません。トランザクションを始めたメソッドは、記録した呼出しの中にありません");
        }
        return new Plan(List.of(new Stub(point, "", "ROLLBACK", point.path("script").asString(),
                List.of("決済やメールの送信のような、データベースの外への作用は取り消せません。別に差し替えてください"))), List.of(), List.of());
    }

    /** 失敗の原因と、その先の処理を、成功した記録と同じ結果にそろえる。どれを勧めるかは、対象アプリが決める。 */
    private static Plan replay(Api api, JsonNode comparison) throws UnavailableException {
        JsonNode made = get(api, "/replay",
                Map.of("base", comparison.path("base").asString(), "target", comparison.path("target").asString()));
        List<Stub> stubs = made.path("stubs").valueStream().filter(stub -> stub.path("recommended").asBoolean())
                .map(stub -> Stub.of(stub, stub)).toList();
        // 結果が同じだった呼出しは、作れなくても困らない。
        List<JsonNode> unavailable = made.path("unavailable").valueStream().filter(call -> call.has("difference")).toList();
        String rollback = comparison.path("rollbackPoints").isEmpty() ? "" : "。--rollback で、更新を取り消すスタブを作れます";
        if (stubs.isEmpty()) {
            throw new UnavailableException(unavailable.isEmpty() ? String.join("。", Stream.concat(
                    Stream.of("結果の違いがないので、そろえるスタブを作れません" + rollback), RecordCommand.blindSpots(comparison).stream())
                    .toList())
                    : "スタブを作れません: " + unavailable.stream().map(RecordStubCommand::reason).collect(Collectors.joining("、")));
        }
        List<String> warnings = new ArrayList<>(RecordCommand.blindSpots(comparison));
        if (comparison.path("outsideCalls").asBoolean()) {
            warnings.add("記録した呼出しの外で失敗した可能性があります" + rollback);
        }
        return new Plan(stubs, unavailable, warnings);
    }

    private static String reason(JsonNode unavailable) {
        return RecordCommand.target(unavailable) + ": " + unavailable.path("reason").asString();
    }

    /** 1つの違いだけを、基準と同じ結果にそろえる。 */
    private Plan aligned(Api api, JsonNode comparison, int number) throws UnavailableException {
        JsonNode difference = difference(comparison, number);
        JsonNode made = get(api, "/record-script", Map.of("id", comparison.path("base").asString(),
                "call", difference.path("base").path("index").asString(), "target", comparison.path("target").asString(),
                "targetCall", difference.path("target").path("index").asString()));
        // 勧める形は先頭にある。いつも返す形は、必ずある。
        JsonNode chosen = made.path("forms").valueStream()
                .filter(form -> !always || form.path("form").asString().equals("UNCONDITIONAL")).findFirst().orElseThrow();
        return new Plan(List.of(Stub.of(made, chosen)), List.of(), List.of());
    }

    private static JsonNode difference(JsonNode comparison, int number) throws UnavailableException {
        JsonNode differences = comparison.path("differences");
        if (number < 1 || number > differences.size()) {
            throw new UnavailableException("違い [%d] はありません。違いは %d 件です".formatted(number, differences.size()));
        }
        JsonNode difference = differences.path(number - 1);
        if (difference.path("kind").asString().equals("CALL")) {
            throw new UnavailableException("違い [%d] は、片方だけの呼出しなので、これだけではスタブを作れません".formatted(number));
        }
        return difference;
    }

    /** Web コンソールで保存するときと同じ名前。オーバーロードを区別できる短い表記は、クラスを読める対象アプリに聞く。 */
    private Path file(Api api, Stub stub) throws UnavailableException {
        String className = stub.target().path("className").asString();
        String method = stub.target().path("method").asString();
        String name = get(api, "/methods", Map.of("className", className)).path("methods").valueStream()
                .filter(each -> each.path("method").asString().equals(method))
                .map(each -> each.path("shortMethod").asString()).findFirst().orElse(method);
        return dir.resolve(className).resolve(stub.named(name) + ".js");
    }

    /** 一部だけを書いて終わらないよう、書けるかをすべて確かめてから書く。 */
    private void write(Map<Path, Stub> files) throws UnavailableException {
        try {
            for (Map.Entry<Path, Stub> each : files.entrySet()) {
                // 人が直したものを消さない。同じ内容なら、作り直しても変わらない。
                if (!force && Files.exists(each.getKey()) && !content(each.getValue()).equals(Files.readString(each.getKey()))) {
                    throw new UnavailableException("内容の違うファイルがすでにあります。置き換えるなら --force を付けてください: " + each.getKey());
                }
            }
            for (Map.Entry<Path, Stub> each : files.entrySet()) {
                Files.createDirectories(each.getKey().toAbsolutePath().getParent());
                Files.writeString(each.getKey(), content(each.getValue()));
            }
        } catch (IOException e) {
            throw new UnavailableException("ファイルを書けません: " + e);
        }
    }

    private static String content(Stub stub) {
        return stub.script() + "\n";
    }

    private void print(Settings settings, JsonNode comparison, Plan plan, Map<Path, Stub> files) {
        if (settings.json()) {
            ObjectNode doc = Json.MAPPER.createObjectNode();
            doc.set("base", comparison.path("base"));
            doc.set("target", comparison.path("target"));
            var stubs = doc.putArray("stubs");
            files.forEach((file, stub) -> {
                ObjectNode each = stubs.addObject();
                each.put("file", file.toString());
                each.set("className", stub.target().path("className"));
                each.set("method", stub.target().path("method"));
                if (!stub.name().isEmpty()) {
                    each.put("name", stub.name());
                }
                each.put("form", stub.form());
                var warnings = each.putArray("warnings");
                stub.warnings().forEach(warnings::add);
            });
            doc.putArray("unavailable").addAll(plan.unavailable());
            var warnings = doc.putArray("warnings");
            plan.warnings().forEach(warnings::add);
            root().printJson(doc);
            return;
        }
        var out = root().out();
        out.println("compared: base=" + RecordCommand.number(comparison.path("base")) + " target="
                + RecordCommand.number(comparison.path("target")));
        files.forEach((file, stub) -> {
            out.println("OK " + file);
            out.println("  target: " + stub.named(RecordCommand.target(stub.target())));
            out.println("  form: " + stub.form());
            stub.warnings().forEach(warning -> out.println(Render.indent("warning: " + warning, "  ")));
        });
        plan.unavailable().forEach(each -> out.println(Render.indent("warning: スタブを作れません: " + reason(each), "")));
        plan.warnings().forEach(warning -> out.println("warning: " + warning));
        out.println("total=" + files.size());
    }
}
