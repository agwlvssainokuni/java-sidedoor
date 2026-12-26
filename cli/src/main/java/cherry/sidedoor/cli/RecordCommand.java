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
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import org.jspecify.annotations.Nullable;

import picocli.CommandLine.Command;
import picocli.CommandLine.Option;
import picocli.CommandLine.ParameterException;
import picocli.CommandLine.Parameters;
import tools.jackson.databind.JsonNode;

@Command(name = "record", description = "リクエストの記録と比較を行う",
        subcommands = { RecordCommand.Start.class, RecordCommand.Stop.class, RecordCommand.Status.class,
                RecordCommand.ListRecords.class, RecordCommand.Show.class, RecordCommand.Compare.class,
                RecordCommand.Clear.class })
final class RecordCommand {

    private static final Pattern ID = Pattern.compile("#?(\\d{1,18})");

    /** {@code id} のうち、番号に使う桁。 */
    private static final long NUMBERS = 100_000;

    /** 人に見せる番号。対象アプリのメッセージや Web コンソールに出るものと同じ。 */
    private static String number(JsonNode id) {
        return "#" + id.asLong() % NUMBERS;
    }

    private static String join(JsonNode array, String separator) {
        return array.valueStream().map(JsonNode::asString).collect(Collectors.joining(separator));
    }

    private static String target(JsonNode call) {
        return call.path("className").asString() + "#" + call.path("method").asString();
    }

    /** 引数の型の代わりに、引数の値を並べる。 */
    private static String invocation(JsonNode call) {
        return target(call).replaceFirst("\\(.*", "") + "(" + join(call.path("arguments"), ", ") + ")";
    }

    private static String exception(JsonNode exception) {
        String message = Json.str(exception, "message");
        return exception.path("type").asString() + (message == null ? "" : ": " + message);
    }

    private static String result(JsonNode call) {
        String result = Json.str(call, "result");
        return result == null ? "(戻り値なし)" : result;
    }

    private static String header(JsonNode record) {
        return number(record.path("id")) + " " + record.path("status").asString() + " "
                + record.path("request").asString() + " startedAt=" + record.path("startedAt").asString() + " calls="
                + record.path("callCount").asString();
    }

    private static void addMarks(List<String> lines, JsonNode node, String indent) {
        String marks = Stream.of("replaced", "rolledBack").filter(mark -> node.path(mark).asBoolean())
                .collect(Collectors.joining(", "));
        if (!marks.isEmpty()) {
            lines.add(indent + "marks: " + marks);
        }
    }

    /** start、stop、status は、同じ形の応答を返す。 */
    abstract static class Recording extends SingleCommand {
        @Override
        String path() {
            return "/recording";
        }

        @Override
        List<String> textLines(JsonNode body) {
            return List.of("recording=" + body.path("enabled").asBoolean(), "masked=" + join(body.path("masked"), ","));
        }
    }

    @Command(name = "start", description = "記録を始める")
    static final class Start extends Recording {
        @Override
        String httpMethod() {
            return "PUT";
        }

        @Override
        String jsonBody() {
            return "{\"enabled\":true}";
        }
    }

    @Command(name = "stop", description = "記録を止める(記録は残る)")
    static final class Stop extends Recording {
        @Override
        String httpMethod() {
            return "PUT";
        }

        @Override
        String jsonBody() {
            return "{\"enabled\":false}";
        }
    }

    @Command(name = "status", description = "記録しているかと、隠す値の名前を表示する")
    static final class Status extends Recording {
        @Override
        String httpMethod() {
            return "GET";
        }
    }

    @Command(name = "list", description = "記録したリクエストを、新しい順に一覧する")
    static final class ListRecords extends SingleCommand {
        @Override
        String httpMethod() {
            return "GET";
        }

        @Override
        String path() {
            return "/records";
        }

        @Override
        List<String> textLines(JsonNode body) {
            List<String> lines = new ArrayList<>();
            for (JsonNode record : body.path("records")) {
                lines.add(header(record));
                if (record.has("firstCall")) {
                    lines.add(Render.indent("first: " + invocation(record.path("firstCall")), "  "));
                }
                addMarks(lines, record, "  ");
            }
            lines.add("total=" + body.path("records").size());
            JsonNode suggested = body.path("suggested");
            if (!suggested.isEmpty()) {
                lines.add("suggested: base=" + number(suggested.path("base")) + " target="
                        + number(suggested.path("target")));
            }
            return lines;
        }
    }

    /** 記録を指定するコマンド。 */
    abstract static class Referring extends SingleCommand {

        /** {@code id} も番号も、そのまま API に渡せる。 */
        String id(String text) {
            var matcher = ID.matcher(text);
            if (!matcher.matches()) {
                throw new ParameterException(spec.commandLine(), "記録は、番号(12)か id で指定してください: " + text);
            }
            return matcher.group(1);
        }

        @Override
        String httpMethod() {
            return "GET";
        }
    }

    @Command(name = "show", description = "1つの記録の、呼出しの一覧を表示する")
    static final class Show extends Referring {
        /** 必須なので、picocli が実行前に必ず入れる。 */
        @SuppressWarnings("NullAway.Init")
        @Parameters(paramLabel = "ID", description = "record list に出る番号(12)か、記録の id")
        String id;

        @Override
        String path() {
            return "/record";
        }

        @Override
        Map<String, String> query() {
            return Map.of("id", id(id));
        }

        @Override
        List<String> textLines(JsonNode body) {
            List<String> lines = new ArrayList<>();
            lines.add(header(body));
            addMarks(lines, body, "  ");
            if (body.has("exception")) {
                lines.add(Render.indent("exception: " + exception(body.path("exception")), "  "));
            }
            if (body.path("truncated").asBoolean()) {
                lines.add("  truncated: 呼出しが多すぎるので、途中から記録していません");
            }
            body.path("calls").forEach(call -> addCall(lines, call));
            return lines;
        }

        private static void addCall(List<String> lines, JsonNode call) {
            String indent = "  ".repeat(call.path("depth").asInt() + 1);
            String inner = indent + "  ";
            lines.add(indent + target(call));
            if (!call.path("arguments").isEmpty()) {
                lines.add(Render.indent("arguments: " + join(call.path("arguments"), ", "), inner));
            }
            lines.add(Render.indent(call.has("exception") ? "threw: " + exception(call.path("exception"))
                    : "returned: " + result(call), inner));
            addMarks(lines, call, inner);
            if (call.has("transaction")) {
                lines.add(inner + "transaction: " + call.path("transaction").asString());
            }
        }
    }

    @Command(name = "compare", description = "2つの記録を比べる。省いた側は、対象アプリが選ぶ")
    static final class Compare extends Referring {
        @Option(names = "--base", paramLabel = "ID", description = "基準にする記録(成功した1回目)の番号か id")
        @Nullable String base;

        @Option(names = "--target", paramLabel = "ID", description = "比べる記録(失敗した2回目)の番号か id")
        @Nullable String target;

        @Override
        String path() {
            return "/comparison";
        }

        @Override
        Map<String, String> query() {
            Map<String, String> query = new LinkedHashMap<>();
            if (base != null) {
                query.put("base", id(base));
            }
            if (target != null) {
                query.put("target", id(target));
            }
            return query;
        }

        /** 端末では最後の行が見えるので、要点を最後に出す。 */
        @Override
        List<String> textLines(JsonNode body) {
            List<String> lines = new ArrayList<>();
            lines.add("base=" + number(body.path("base")) + " target=" + number(body.path("target")));
            JsonNode differences = body.path("differences");
            for (JsonNode difference : differences) {
                addDifference(lines, difference);
            }
            lines.add("differences=" + differences.size());
            if (body.path("argumentsDiffer").asBoolean()) {
                lines.add("warning: 引数の値が違うリクエストどうしです");
            }
            JsonNode rollbackPoints = body.path("rollbackPoints");
            if (body.path("outsideCalls").asBoolean()) {
                lines.add("warning: 記録した呼出しの外で失敗した可能性があります"
                        + (rollbackPoints.isEmpty() ? "" : "。rollback のメソッドに、更新を取り消すスタブを試してください"));
            }
            rollbackPoints.forEach(point -> lines.add("rollback: " + target(point)));
            if (body.has("suggested")) {
                lines.add("candidate: " + title(differences.path(body.path("suggested").asInt())));
            }
            return lines;
        }

        private static String title(JsonNode difference) {
            return difference.path("kind").asString() + " "
                    + target(difference.path(difference.has("target") ? "target" : "base"));
        }

        private static void addDifference(List<String> lines, JsonNode difference) {
            lines.add(title(difference));
            for (String side : List.of("base", "target")) {
                lines.add(Render.indent(side + ": " + side(difference, side), "  "));
            }
            for (JsonNode place : difference.path("places")) {
                String path = place.path("path").asString();
                lines.add(Render.indent("place: " + (path.isEmpty() ? "戻り値" : path) + ": "
                        + place.path("base").asString("(なし)") + " -> " + place.path("target").asString("(なし)"), "  "));
            }
            if (difference.has("morePlaces")) {
                lines.add("  place: ほか " + difference.path("morePlaces").asInt() + " か所");
            }
        }

        private static String side(JsonNode difference, String side) {
            JsonNode call = difference.path(side);
            if (call.isEmpty()) {
                return "(なし)";
            }
            // CALL では、両側でメソッドが違う。
            String invocation = difference.path("kind").asString().equals("CALL") ? invocation(call)
                    : "(" + join(call.path("arguments"), ", ") + ")";
            return invocation + " -> "
                    + (call.has("exception") ? "threw " + exception(call.path("exception")) : result(call));
        }
    }

    @Command(name = "clear", description = "記録をすべて消す")
    static final class Clear extends SingleCommand {
        @Override
        String httpMethod() {
            return "DELETE";
        }

        @Override
        String path() {
            return "/records";
        }

        @Override
        List<String> textLines(JsonNode body) {
            return List.of("removed=" + body.path("removed").asInt());
        }
    }
}
