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

import org.jspecify.annotations.Nullable;

import picocli.CommandLine.Parameters;
import picocli.CommandLine.ParameterException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;

/** DIR 以下のファイルごとに API を1回呼ぶコマンド。1件の失敗で止めず、全件を処理する。 */
abstract class FileCommand extends BaseCommand {

    /** 1つ以上が必須なので、picocli が実行前に必ず入れる。 */
    @SuppressWarnings("NullAway.Init")
    @Parameters(arity = "1..*", paramLabel = "DIR", description = "スクリプトファイルのルートのディレクトリ(複数指定可)")
    List<Path> dirs;

    /** 1件の結果。{@code response} は応答本文、{@code error} は応答が得られなかったときの説明。 */
    record Result(ScriptFile file, boolean ok, @Nullable JsonNode response, @Nullable String error, List<String> details) {
    }

    /**
     * 1件分の要求を送る。
     *
     * @throws IOException スクリプトファイルを読み込めないとき
     */
    abstract Api.Reply send(Api api, ScriptFile file) throws IOException;

    /** 成功とみなすか。本文のない応答では呼ばない。 */
    boolean succeeded(Api.Reply reply) {
        return reply.ok();
    }

    abstract List<String> successDetails(JsonNode body);

    @Override
    public Integer call() {
        Settings settings = settings();
        for (Path dir : dirs) {
            if (!Files.isDirectory(dir)) {
                throw new ParameterException(spec.commandLine(), "ディレクトリが存在しません: " + dir);
            }
        }
        List<ScriptFile> files;
        try {
            files = ScriptFile.collect(dirs);
        } catch (IOException e) {
            throw new IllegalStateException("ディレクトリを走査できません: " + e, e);
        }

        List<Result> results = new ArrayList<>();
        try (Api api = new Api(settings)) {
            for (ScriptFile f : files) {
                results.add(process(api, f));
            }
        }
        long ng = results.stream().filter(r -> !r.ok()).count();
        if (settings.json()) {
            printJson(results, ng);
        } else {
            printText(results, ng);
        }
        return ng == 0 ? 0 : 1;
    }

    private Result process(Api api, ScriptFile f) {
        Api.Reply reply;
        try {
            reply = send(api, f);
        } catch (IOException e) {
            String msg = "読み込めません: " + e.getMessage();
            return new Result(f, false, null, msg, List.of("error: " + msg));
        }
        JsonNode body = reply.body();
        if (body != null && succeeded(reply)) {
            return new Result(f, true, body, null, successDetails(body));
        }
        return new Result(f, false, reply.body(), reply.error(), Render.failure(reply));
    }

    private void printJson(List<Result> results, long ng) {
        ObjectNode doc = Json.MAPPER.createObjectNode();
        doc.put("total", results.size());
        doc.put("ok", results.size() - ng);
        doc.put("ng", ng);
        var array = doc.putArray("results");
        for (Result r : results) {
            ObjectNode o = array.addObject();
            o.put("file", r.file().path().toString());
            o.put("className", r.file().className());
            o.put("method", r.file().method());
            if (!r.file().name().isEmpty()) {
                o.put("name", r.file().name());
            }
            o.put("ok", r.ok());
            if (r.response() != null) {
                o.set("response", r.response());
            }
            if (r.error() != null) {
                o.put("error", r.error());
            }
        }
        root().printJson(doc);
    }

    private void printText(List<Result> results, long ng) {
        var out = root().out();
        for (Result r : results) {
            out.println((r.ok() ? "OK " : "NG ") + r.file().path());
            String notation = Json.str(r.response(), "method");
            String target = r.file().named(notation == null ? r.file().method() : notation);
            out.println(Render.indent("target: " + r.file().className() + "#" + target, "  "));
            for (String d : r.details()) {
                out.println(Render.indent(d, "  "));
            }
        }
        out.println("total=" + results.size() + " ok=" + (results.size() - ng) + " ng=" + ng);
    }
}
