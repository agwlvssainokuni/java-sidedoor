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
import java.util.List;
import java.util.Map;

import org.jspecify.annotations.Nullable;

import picocli.CommandLine.ArgGroup;
import picocli.CommandLine.Command;
import picocli.CommandLine.Mixin;
import picocli.CommandLine.Option;
import picocli.CommandLine.ParameterException;
import picocli.CommandLine.Parameters;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;

@Command(name = "stub", description = "比べた結果から、スタブのファイルを作る(登録は stub put で行う)")
final class RecordStubCommand extends BaseCommand {

    /** 必須なので、picocli が実行前に必ず入れる。 */
    @SuppressWarnings("NullAway.Init")
    @Parameters(paramLabel = "DIR", description = "スクリプトファイルのルートのディレクトリ。なければ作る")
    Path dir;

    @Mixin
    final RecordCommand.Pair pair = new RecordCommand.Pair();

    /** 何から作るか。指定がなければ、候補から作る。 */
    static final class Source {
        @Option(names = "--difference", paramLabel = "N", description = "候補の代わりに使う違い。record compare に [N] と出る番号")
        @Nullable Integer difference;

        @Option(names = "--rollback", description = "元の処理を動かし、更新だけを取り消すスタブを作る")
        boolean rollback;
    }

    @ArgGroup
    final Source source = new Source();

    @Option(names = "--always", description = "引数によらず、いつも同じ結果を返す形にする")
    boolean always;

    @Option(names = "--force", description = "同じ名前のファイルがあれば、置き換える")
    boolean force;

    /**
     * 作るスタブ。
     *
     * @param target {@code className} と {@code method} を持つもの
     * @param form {@code combined}(登録済みのスクリプトに書き足す)、{@code conditional}(記録と同じ引数のときだけ返す)、
     *     {@code unconditional}(いつも返す)、{@code rollback}(更新だけを取り消す)
     */
    private record Stub(JsonNode target, String form, String script, List<String> warnings) {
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
        if (source.rollback && always) {
            throw new ParameterException(spec.commandLine(), "--rollback と --always は、同時に指定できません");
        }
        try (Api api = new Api(settings)) {
            JsonNode comparison = get(api, "/comparison", query);
            Stub stub = source.rollback ? rollback(comparison) : aligned(api, comparison);
            Path file = file(api, stub.target());
            write(file, stub.script());
            print(settings, comparison, stub, file);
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

    private static Stub rollback(JsonNode comparison) throws UnavailableException {
        // 候補の呼出しを囲むものが、先頭にある。
        JsonNode point = comparison.path("rollbackPoints").path(0);
        if (point.isMissingNode()) {
            throw new UnavailableException("更新を取り消す場所がありません。トランザクションを始めたメソッドは、記録した呼出しの中にありません");
        }
        return new Stub(point, "rollback", point.path("script").asString(),
                List.of("決済やメールの送信のような、データベースの外への作用は取り消せません。別に差し替えてください"));
    }

    /** 基準と同じ結果にそろえるもの。登録済みのスクリプトに書き足せるなら、先に作った分が効かなくならないよう、書き足す。 */
    private Stub aligned(Api api, JsonNode comparison) throws UnavailableException {
        JsonNode difference = difference(comparison);
        JsonNode made = get(api, "/record-script", Map.of("id", comparison.path("base").asString(),
                "call", difference.path("base").path("index").asString(), "target", comparison.path("target").asString(),
                "targetCall", difference.path("target").path("index").asString()));
        String form = made.path("conditional").asBoolean() ? "conditional" : "unconditional";
        JsonNode chosen = made;
        String other = always ? "unconditional" : "combined";
        if (made.has(other)) {
            form = other;
            chosen = made.path(other);
        }

        List<String> warnings = new ArrayList<>();
        chosen.path("notes").forEach(note -> warnings.add(note.asString()));
        if (comparison.path("outsideCalls").asBoolean()) {
            warnings.add("記録した呼出しの外で失敗した可能性があります。--rollback で、更新を取り消すスタブを作れます");
        }
        if (made.path("widened").asBoolean() && !form.equals("unconditional")) {
            warnings.add("引数の値が違うリクエストと比べたので、値の違う引数を条件から外しています。ほかの処理にも効くことがあります");
        }
        if (made.path("registered").asBoolean() && !form.equals("combined")) {
            warnings.add("登録すると、いまのスタブと置き換わります");
        }
        return new Stub(made, form, chosen.path("script").asString(), warnings);
    }

    private JsonNode difference(JsonNode comparison) throws UnavailableException {
        JsonNode differences = comparison.path("differences");
        if (source.difference == null && !comparison.has("suggested")) {
            throw new UnavailableException("結果の違いがないので、そろえるスタブを作れません"
                    + (comparison.path("rollbackPoints").isEmpty() ? "" : "。--rollback で、更新を取り消すスタブを作れます"));
        }
        int index = source.difference == null ? comparison.path("suggested").asInt() : source.difference - 1;
        if (index < 0 || index >= differences.size()) {
            throw new UnavailableException("違い [%d] はありません。違いは %d 件です".formatted(index + 1, differences.size()));
        }
        JsonNode difference = differences.path(index);
        if (difference.path("kind").asString().equals("CALL")) {
            throw new UnavailableException("違い [%d] は、呼び出したメソッドが違うので、そろえるスタブを作れません".formatted(index + 1));
        }
        return difference;
    }

    /** Web コンソールで保存するときと同じ名前。オーバーロードを区別できる短い表記は、クラスを読める対象アプリに聞く。 */
    private Path file(Api api, JsonNode target) throws UnavailableException {
        String className = target.path("className").asString();
        String method = target.path("method").asString();
        String name = get(api, "/methods", Map.of("className", className)).path("methods").valueStream()
                .filter(each -> each.path("method").asString().equals(method))
                .map(each -> each.path("shortMethod").asString()).findFirst().orElse(method);
        return dir.resolve(className).resolve(name + ".js");
    }

    private void write(Path file, String script) throws UnavailableException {
        // 人が直したものを消さない。
        if (Files.exists(file) && !force) {
            throw new UnavailableException("ファイルがすでにあります。置き換えるなら --force を付けてください: " + file);
        }
        try {
            Files.createDirectories(file.toAbsolutePath().getParent());
            Files.writeString(file, script + "\n");
        } catch (IOException e) {
            throw new UnavailableException("ファイルを書けません: " + e);
        }
    }

    private void print(Settings settings, JsonNode comparison, Stub stub, Path file) {
        if (settings.json()) {
            ObjectNode doc = Json.MAPPER.createObjectNode();
            doc.put("file", file.toString());
            doc.set("className", stub.target().path("className"));
            doc.set("method", stub.target().path("method"));
            doc.set("base", comparison.path("base"));
            doc.set("target", comparison.path("target"));
            doc.put("form", stub.form());
            var warnings = doc.putArray("warnings");
            stub.warnings().forEach(warnings::add);
            root().printJson(doc);
            return;
        }
        var out = root().out();
        out.println("OK " + file);
        out.println("  target: " + RecordCommand.target(stub.target()));
        out.println("  compared: base=" + RecordCommand.number(comparison.path("base")) + " target="
                + RecordCommand.number(comparison.path("target")));
        out.println("  form: " + stub.form());
        stub.warnings().forEach(warning -> out.println(Render.indent("warning: " + warning, "  ")));
    }
}
