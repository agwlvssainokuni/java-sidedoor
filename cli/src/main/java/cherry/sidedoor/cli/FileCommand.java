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

import picocli.CommandLine.Parameters;
import picocli.CommandLine.ParameterException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;

/** DIR 以下のファイルごとに API を1回呼ぶコマンド。1件の失敗で止めず、全件を処理する。 */
abstract class FileCommand extends BaseCommand {

    @Parameters(arity = "1..*", paramLabel = "DIR", description = "スクリプトファイルのルートのディレクトリ(複数指定可)")
    List<Path> dirs;

    /** 1件の結果。{@code response} は応答本文、{@code error} は応答が得られなかったときの説明。 */
    record Result(ScriptFile file, boolean ok, JsonNode response, String error, List<String> details) {
    }

    /** ファイルの中身を読むか(remove・show は読まない)。 */
    abstract boolean readsContent();

    /** Bean 名を送るか。 */
    boolean sendsBean() {
        return false;
    }

    abstract Api.Reply send(Api api, ScriptFile file, String content, String beanName);

    abstract boolean succeeded(Api.Reply reply);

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
        String content = null;
        String bean = null;
        if (readsContent()) {
            try {
                content = ScriptFile.read(f.path());
            } catch (IOException e) {
                String msg = "読み込めません: " + e.getMessage();
                return new Result(f, false, null, msg, List.of("error: " + msg));
            }
            if (sendsBean()) {
                bean = ScriptFile.beanName(content);
            }
        }
        Api.Reply reply = send(api, f, content, bean);
        if (succeeded(reply)) {
            return new Result(f, true, reply.body(), null, successDetails(reply.body()));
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
            String method = r.response() != null && Json.str(r.response(), "method") != null
                    ? Json.str(r.response(), "method") : r.file().method();
            out.println(Render.indent("target: " + r.file().className() + "#" + method, "  "));
            for (String d : r.details()) {
                out.println(Render.indent(d, "  "));
            }
        }
        out.println("total=" + results.size() + " ok=" + (results.size() - ng) + " ng=" + ng);
    }
}
