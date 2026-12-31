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

    /** 子のコマンドの {@code --help} に共通の、ファイルの置き方。footer は書式文字列なので、{@code %} は {@code %%} と書く。 */
    static final String LAYOUT = """
            ファイルの置き方: DIR/<完全修飾のクラス名>/<メソッド>.js
              com.example.PriceService/calculate.js
              com.example.PriceService/find(String,int).js
                オーバーロードは、引数の型で区別する
              com.example.PriceService/find(String,int)@A-001.js
                同じメソッドの2つ目からは、@ の後に名前を付ける""";

    /** 1つ以上が必須なので、picocli が実行前に必ず入れる。 */
    @SuppressWarnings("NullAway.Init")
    @Parameters(arity = "1..*", paramLabel = "DIR", description = "スクリプトファイルのルートのディレクトリ(複数指定可)")
    List<Path> dirs;

    /** 1件の結果。{@code response} は応答本文、{@code error} は応答が得られなかったか、応答だけでは分からない誤りがあるときの説明。 */
    record Result(ScriptFile file, boolean ok, @Nullable JsonNode response, @Nullable String error, List<String> details) {
    }

    /**
     * 全件を処理した後に、ファイルにないスタブを外した結果。
     *
     * @param errors 外さなかったか、外せなかった理由
     */
    record Removal(List<Target> removed, List<String> errors) {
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

    /** 成功の応答でも、失敗とする理由。なければ null。 */
    @Nullable String problem(ScriptFile file, JsonNode body) {
        return null;
    }

    abstract List<String> successDetails(JsonNode body);

    /** 全件を処理した後に、ファイルにないスタブを外す。外すように指定されていなければ、何もせずに null を返す。 */
    @Nullable Removal removeOthers(Api api, List<Result> results) {
        return null;
    }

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
        Removal removal;
        try (Api api = new Api(settings)) {
            for (ScriptFile f : files) {
                results.add(process(api, f));
            }
            removal = removeOthers(api, results);
        }
        // 置き方の誤りに気付けるようにする。外さなかった理由を出すときは、それが案内を兼ねる。
        if (files.isEmpty() && (removal == null || removal.errors().isEmpty())) {
            root().err().println("注意: スクリプトファイル(.js)が1件もありません。DIR/<クラス名>/<メソッド>.js の形で置いてください");
        }
        long ng = results.stream().filter(r -> !r.ok()).count();
        if (settings.json()) {
            printJson(results, ng, removal);
        } else {
            printText(results, ng, removal);
        }
        return ng == 0 && (removal == null || removal.errors().isEmpty()) ? 0 : 1;
    }

    Result process(Api api, ScriptFile f) {
        if (f.garbled()) {
            return failed(f, null, "ファイル名を読めません。文字コードの設定(LC_ALL など)を UTF-8 にしてください");
        }
        Api.Reply reply;
        try {
            reply = send(api, f);
        } catch (IOException e) {
            return failed(f, null, "読み込めません: " + e.getMessage());
        }
        JsonNode body = reply.body();
        if (body != null && succeeded(reply)) {
            String problem = problem(f, body);
            return problem == null ? new Result(f, true, body, null, successDetails(body)) : failed(f, body, problem);
        }
        return new Result(f, false, reply.body(), reply.error(), Render.failure(reply));
    }

    private static Result failed(ScriptFile f, @Nullable JsonNode response, String error) {
        return new Result(f, false, response, error, List.of("error: " + error));
    }

    private void printJson(List<Result> results, long ng, @Nullable Removal removal) {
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
        if (removal != null) {
            var removed = doc.putArray("removed");
            for (Target stub : removal.removed()) {
                stub.query().forEach(removed.addObject()::put);
            }
            if (!removal.errors().isEmpty()) {
                doc.put("error", String.join("\n", removal.errors()));
            }
            printErrors(removal);
        }
        root().printJson(doc);
    }

    private void printText(List<Result> results, long ng, @Nullable Removal removal) {
        var out = root().out();
        for (Result r : results) {
            out.println((r.ok() ? "OK " : "NG ") + r.file().path());
            String notation = Json.str(r.response(), "method");
            String target = Target.named(notation == null ? r.file().method() : notation, r.file().name());
            out.println(Render.indent("target: " + r.file().className() + "#" + target, "  "));
            for (String d : r.details()) {
                out.println(Render.indent(d, "  "));
            }
        }
        String total = "total=" + results.size() + " ok=" + (results.size() - ng) + " ng=" + ng;
        long ineffective = results.stream().filter(r -> Json.str(r.response(), "ineffective") != null).count();
        if (ineffective > 0) {
            // 件数が多いと、1件ずつの理由は流れて見えなくなる。
            total += " ineffective=" + ineffective;
        }
        if (removal != null) {
            removal.removed().forEach(stub -> out.println("REMOVED " + stub));
            printErrors(removal);
            total += " removed=" + removal.removed().size();
        }
        out.println(total);
    }

    private void printErrors(Removal removal) {
        removal.errors().forEach(error -> root().err().println("エラー: " + error));
    }
}
