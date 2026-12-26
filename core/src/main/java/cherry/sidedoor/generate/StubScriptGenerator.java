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

package cherry.sidedoor.generate;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.function.IntFunction;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import org.jspecify.annotations.Nullable;
import org.springframework.core.MethodParameter;

import cherry.sidedoor.ErrorCode;
import cherry.sidedoor.SidedoorException;
import cherry.sidedoor.generate.ProposedStub.Kind;
import cherry.sidedoor.generate.ResultScripts.Code;
import cherry.sidedoor.generate.ResultScripts.Outcome;
import cherry.sidedoor.generate.StubScript.Form;
import cherry.sidedoor.record.CallRecord;
import cherry.sidedoor.record.RequestRecord;
import cherry.sidedoor.resolve.ClassResolver;
import cherry.sidedoor.resolve.MethodNotation;
import cherry.sidedoor.resolve.MethodResolver;
import cherry.sidedoor.resolve.MethodSelection;
import cherry.sidedoor.script.ScriptEvaluator;
import cherry.sidedoor.script.ScriptException;
import cherry.sidedoor.script.ValueConverter;
import cherry.sidedoor.value.ThrownException;
import cherry.sidedoor.value.ValueSnapshot;
import cherry.sidedoor.value.ValueSnapshot.Entries;
import cherry.sidedoor.value.ValueSnapshot.Fields;
import cherry.sidedoor.value.ValueSnapshot.Items;
import cherry.sidedoor.value.ValueSnapshot.Omitted;
import cherry.sidedoor.value.ValueSnapshot.OptionalValue;
import tools.jackson.databind.exc.UnrecognizedPropertyException;

/**
 * 記録した呼出しと同じ結果になる、スタブのスクリプトを作る。
 *
 * <p>引数の条件、注意、コメントを組み立てて、スクリプトの全体にする。1つの結果を表す式は、{@link ResultScripts} が作る。
 * そこでは、作った式をその場で評価し、スタブと同じ方法で戻り値の型へ変換して、記録した値と比べている。
 */
public class StubScriptGenerator {

    /** 条件に書く、引数の組の数の上限。 */
    private static final int MAX_BRANCHES = 50;

    private static final int MAX_NOTES = 10;

    private static final int MAX_NOTE = 300;

    private final ClassResolver classResolver;

    private final ScriptEvaluator scriptEvaluator;

    private final ResultScripts results;

    public StubScriptGenerator(ClassResolver classResolver, ScriptEvaluator scriptEvaluator,
            ValueConverter valueConverter) {
        this.classResolver = classResolver;
        this.scriptEvaluator = scriptEvaluator;
        this.results = new ResultScripts(scriptEvaluator, valueConverter);
    }

    /**
     * 比べた相手。
     *
     * @param call 同じメソッドの呼出し
     */
    public record Counterpart(RequestRecord record, CallRecord call) {
    }

    /**
     * スタブの案を作る。登録はしない。
     *
     * @param call {@code record} の中の呼出し
     * @param counterpart 比べた相手。なければ null
     * @param registered 同じメソッドに登録済みのスクリプト。なければ null
     */
    public ProposedStub propose(RequestRecord record, CallRecord call, @Nullable Counterpart counterpart,
            @Nullable String registered) {
        StubScript made = generate(record, call, counterpart == null ? null : counterpart.call());
        // 日時のように毎回変わる引数なら、条件から外れてよい。内容の違うリクエストでは、見分けに要る引数まで外れる。
        boolean widened = counterpart != null && counterpart.record().differsInArguments(record)
                && !counterpart.call().arguments().equals(call.arguments());
        Function<Kind, List<String>> warnings = kind -> {
            List<String> lines = new ArrayList<>();
            if (kind == Kind.UNCONDITIONAL && !call.arguments().isEmpty()) {
                lines.add("引数によらず、いつもこの結果を返すので、ほかの処理でも、元の処理を行わなくなります");
            }
            if (kind != Kind.UNCONDITIONAL && widened) {
                lines.add("引数の違うリクエストと比べたので、値の違う引数を条件から外しています。残りの引数が同じなら、ほかの処理にもこの結果を返します");
            }
            if (kind != Kind.COMBINED && registered != null) {
                lines.add("登録すると、いまのスタブと置き換わります");
            }
            return lines;
        };
        List<ProposedStub.Form> forms = new ArrayList<>();
        // 置き換えると、先に登録した引数の分が効かなくなるので、書き足せるなら、それを勧める。
        Form combined = registered == null ? null : combine(made, registered);
        if (combined != null) {
            forms.add(proposed(Kind.COMBINED, combined, warnings));
        }
        Kind kind = made.conditional() ? Kind.CONDITIONAL : Kind.UNCONDITIONAL;
        forms.add(proposed(kind, new Form(made.script(), made.notes()), warnings));
        if (made.unconditional() != null) {
            forms.add(proposed(Kind.UNCONDITIONAL, made.unconditional(), warnings));
        }
        return new ProposedStub(made.className(), made.method(), forms);
    }

    private static ProposedStub.Form proposed(Kind kind, Form form, Function<Kind, List<String>> warnings) {
        return new ProposedStub.Form(kind, form.script(), form.notes(), warnings.apply(kind));
    }

    /**
     * スクリプトを作る。
     *
     * <p>ほかの処理に記録した値が紛れ込まないよう、できるだけ、記録と同じ引数のときだけ結果を返す形にする。同じメソッドの
     * 呼出しは、すべて1つにまとめる。スタブはメソッドごとに1つしか登録できないためである。
     *
     * @param call {@code record} の中の呼出し
     * @param counterpart 比べた相手の、同じメソッドの呼出し。値の違う引数や項目は、毎回変わるとみなして条件に含めない
     */
    StubScript generate(RequestRecord record, CallRecord call, @Nullable CallRecord counterpart) {
        Outcome requested = Outcome.of(call);
        String reason = requested.unavailable();
        if (reason != null) {
            throw new SidedoorException(ErrorCode.SCRIPT_UNAVAILABLE,
                    "この呼出しの結果からは、スクリプトを作れません: " + reason);
        }
        String className = call.target().className();
        Class<?> type = classResolver.resolve(className);
        Method method = MethodResolver.resolve(type, call.target().method());
        MethodParameter returnType = new MethodParameter(method, -1).withContainingClass(type);
        Code code = results.write(requested, returnType);

        // 要求された呼出しを先頭にする。
        List<CallRecord> calls = Stream.concat(Stream.of(call), record.calls().stream()
                .filter(each -> each.index() != call.index() && each.target().equals(call.target()))).toList();
        boolean uniform = calls.stream().map(Outcome::of).distinct().count() == 1;
        ArgumentKeys keys = new ArgumentKeys(MethodSelection.resolvedParameterTypes(method, type), record, calls,
                counterpart, uniform);
        Map<List<ValueSnapshot>, Outcome> outcomes = new LinkedHashMap<>();
        calls.forEach(each -> outcomes.putIfAbsent(keys.values(each), Outcome.of(each)));
        boolean conditional = !keys.isEmpty() && (!uniform || outcomes.size() <= MAX_BRANCHES);
        List<String> comments = new ArrayList<>(keys.comments(conditional));

        String title = "// 記録 #%d の %s と同じ結果にする".formatted(record.number(), MethodNotation.shortened(method));
        Set<String> notes = new LinkedHashSet<>();
        if (record.truncated()) {
            notes.add("呼出しが多すぎて途中から記録していないので、後の呼出しとは結果が違うかもしれません");
        }
        Set<String> unconditionalNotes = new LinkedHashSet<>(notes);
        if (!uniform) {
            unconditionalNotes.add("同じメソッドが %d 回呼ばれ、結果が違いますが、%sどの呼出しにも、この結果を返します"
                    .formatted(calls.size(), conditional ? "" : "引数では区別できません。"));
        }
        unconditionalNotes.addAll(code.notes());
        if (!conditional) {
            if (!call.argumentValues().isEmpty()) {
                comments.add("%sので、引数によらず、いつもこの結果を返します".formatted(keys.isEmpty()
                        ? "条件にできる引数がない" : "引数の組が %d ある".formatted(outcomes.size())));
            }
            Form form = compose(title, unconditionalNotes, comments, code.script());
            return new StubScript(className, call.target().method(), form.script(), form.notes(), false, null);
        }
        notes.addAll(keys.warnings());
        if (!uniform) {
            notes.addAll(keys.doubts());
            if (calls.stream().anyMatch(each -> !Outcome.of(each).equals(outcomes.get(keys.values(each))))) {
                notes.add("引数で区別できない呼出しに、結果の違うものがあります。そのうちの1つの結果を返します");
            }
        }
        String body = branches(outcomes, keys,
                outcome -> outcome.equals(requested) ? code : results.write(outcome, returnType), notes);
        Form form = compose(title, notes, comments, body);
        return new StubScript(className, call.target().method(), form.script(), form.notes(), true,
                compose(title, unconditionalNotes, List.of(), code.script()));
    }

    /**
     * 記録から作った条件を、登録済みのスクリプトに書き足した形を作る。
     *
     * <p>スタブはメソッドごとに1つしか登録できず、置き換えると、先に登録した引数の分が効かなくなるためである。
     *
     * @param made {@link #generate} が作ったもの
     * @param registered 登録済みのスクリプト
     * @return どちらかが、記録から作った条件付きの形でなければ null
     */
    @Nullable Form combine(StubScript made, String registered) {
        ConditionalScript added = made.conditional() ? ConditionalScript.parse(made.script()) : null;
        ConditionalScript existing = ConditionalScript.parse(registered);
        if (added == null || existing == null) {
            return null;
        }
        String script = existing.with(added).text();
        try {
            scriptEvaluator.checkSyntax(script);
        } catch (ScriptException e) {
            return null;
        }
        return new Form(script, made.notes());
    }

    /**
     * スクリプトの全体を作る。
     *
     * @param comments 応答には含めず、スクリプトだけに書くもの
     */
    private static Form compose(String title, Set<String> notes, List<String> comments, String body) {
        List<String> lines = limit(notes);
        return new Form(Stream.of(Stream.of(title), lines.stream().map(note -> "// 注意: " + note),
                comments.stream().filter(comment -> !notes.contains(comment))
                        .map(comment -> "// " + singleLine(comment)),
                Stream.of(body)).flatMap(Function.identity()).collect(Collectors.joining("\n")), lines);
    }

    /** 引数で分ける。同じ結果になる引数の組は、1つの条件にまとめる。 */
    private static String branches(Map<List<ValueSnapshot>, Outcome> outcomes, ArgumentKeys keys,
            Function<Outcome, Code> write, Set<String> notes) {
        if (outcomes.size() > MAX_BRANCHES) {
            notes.add("引数の組が %d あるので、%d だけを書いています。ほかの引数では、元の処理を行います"
                    .formatted(outcomes.size(), MAX_BRANCHES));
        }
        // 1 と 1L のように、違う値でも同じ条件になることがある。
        Map<Outcome, Set<List<String>>> conditions = outcomes.entrySet().stream().limit(MAX_BRANCHES)
                .collect(Collectors.groupingBy(Map.Entry::getValue, LinkedHashMap::new,
                        Collectors.mapping(entry -> keys.conditions(entry.getKey()),
                                Collectors.toCollection(LinkedHashSet::new))));
        List<String> branches = new ArrayList<>();
        conditions.forEach((outcome, alternatives) -> {
            String reason = outcome.unavailable();
            if (reason != null) {
                notes.add("結果を写せなかった呼出しがあります(%s)。その引数では、元の処理を行います".formatted(reason));
                return;
            }
            Code code = write.apply(outcome);
            notes.addAll(code.notes());
            branches.add(ConditionalScript.branch(anyOf(alternatives), code.statement()));
        });
        return ConditionalScript.of(branches).text();
    }

    /** どれかの引数の組に当てはまるかを調べる式。 */
    private static String anyOf(Set<List<String>> alternatives) {
        if (alternatives.size() == 1) {
            return join(alternatives.iterator().next(), "&&", ConditionalScript.CONTINUATION);
        }
        return join(alternatives.stream()
                .map(conditions -> conditions.size() == 1 ? conditions.getFirst()
                        : "(" + join(conditions, "&&", ConditionalScript.CONTINUATION + 4) + ")")
                .toList(), "||", ConditionalScript.CONTINUATION);
    }

    /** 短ければ1行に、長ければ1つずつ改行してつなぐ。 */
    private static String join(List<String> conditions, String operator, int indent) {
        String line = String.join(" " + operator + " ", conditions);
        return line.length() <= ScriptWriter.MAX_WIDTH && line.indexOf('\n') < 0 ? line
                : String.join("\n" + " ".repeat(indent) + operator + " ", conditions);
    }

    private static List<String> limit(Set<String> notes) {
        List<String> lines = notes.stream().map(StubScriptGenerator::singleLine).toList();
        if (lines.size() <= MAX_NOTES) {
            return lines;
        }
        return Stream.concat(lines.stream().limit(MAX_NOTES),
                Stream.of("ほか %d 件".formatted(lines.size() - MAX_NOTES))).toList();
    }

    /** コメントから抜け出してコードとして動くことのないよう、改行などを空白にする。 */
    private static String singleLine(String note) {
        StringBuilder line = new StringBuilder();
        note.codePoints().limit(MAX_NOTE)
                .forEach(c -> line.appendCodePoint(ScriptWriter.isInvisible(c) ? ' ' : c));
        return note.codePointCount(0, note.length()) > MAX_NOTE ? line.append('…').toString() : line.toString();
    }
}