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
import java.lang.reflect.Parameter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import org.jspecify.annotations.Nullable;
import org.springframework.core.MethodParameter;

import cherry.sidedoor.ErrorCode;
import cherry.sidedoor.SidedoorException;
import cherry.sidedoor.generate.ProposedStub.Kind;
import cherry.sidedoor.generate.ResultScripts.Code;
import cherry.sidedoor.generate.ResultScripts.Outcome;
import cherry.sidedoor.generate.StubScript.Conditional;
import cherry.sidedoor.generate.StubScript.Form;
import cherry.sidedoor.record.CallRecord;
import cherry.sidedoor.record.CallTarget;
import cherry.sidedoor.record.RequestRecord;
import cherry.sidedoor.resolve.ClassResolver;
import cherry.sidedoor.resolve.MethodNotation;
import cherry.sidedoor.resolve.MethodResolver;
import cherry.sidedoor.resolve.MethodSelection;
import cherry.sidedoor.script.ScriptEvaluator;
import cherry.sidedoor.script.ValueConverter;
import cherry.sidedoor.value.ValueSnapshot;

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

    private final ResultScripts results;

    public StubScriptGenerator(ClassResolver classResolver, ScriptEvaluator scriptEvaluator,
            ValueConverter valueConverter) {
        this.classResolver = classResolver;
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
     * どちらの形のスクリプトを作るのにも使う材料。
     *
     * @param title スクリプトの先頭に書く題
     * @param notes どちらの形にも付ける注意
     * @param code 要求された呼出しの結果
     * @param calls 同じメソッドのすべての呼出し。先頭は、要求された呼出し
     * @param uniform どの呼出しも同じ結果か
     * @param outcomes 引数の組ごとの結果。先頭は、要求された呼出しのもの
     */
    private record Material(String title, List<String> notes, Code code, List<CallRecord> calls, boolean uniform,
            ArgumentKeys keys, Map<List<ValueSnapshot>, Outcome> outcomes) {
    }

    /**
     * スタブの案を作る。登録はしない。
     *
     * @param call {@code record} の中の呼出し
     * @param counterpart 比べた相手。なければ null
     * @param registered 置き換えることになるものがあれば、注意を付けるために調べる
     */
    public ProposedStub propose(RequestRecord record, CallRecord call, @Nullable Counterpart counterpart,
            RegisteredScripts registered) {
        StubScript made = generate(record, call, counterpart == null ? null : counterpart.call());
        List<ProposedStub.Form> forms = new ArrayList<>();
        Conditional conditional = made.conditional();
        if (conditional != null) {
            List<String> warnings = conditional.warnings();
            // 日時のように毎回変わる引数なら、条件から外れてよい。内容の違うリクエストでは、見分けに要る引数まで外れる。
            if (counterpart != null && counterpart.record().differsInArguments(record)
                    && !counterpart.call().arguments().equals(call.arguments())) {
                warnings = List.of("引数の違うリクエストと比べたので、値の違う引数を条件から外しています。残りの引数が同じなら、ほかの処理にもこの結果を返します");
            }
            forms.add(proposed(Kind.CONDITIONAL, conditional.name(), conditional.form(), warnings,
                    registered.script(call.target(), conditional.name())));
        }
        List<String> warnings = call.arguments().isEmpty() ? List.of()
                : List.of("引数によらず、いつもこの結果を返すので、ほかの処理でも、元の処理を行わなくなります");
        // 名前なしは最後に動くので、条件に合うときだけ返すほかのスタブを隠さない。
        forms.add(proposed(Kind.UNCONDITIONAL, "", made.unconditional(), warnings,
                registered.script(call.target(), "")));
        return new ProposedStub(made.className(), made.method(), forms);
    }

    /** @param existing いま同じ名前で登録してあるスクリプト。なければ null */
    private static ProposedStub.Form proposed(Kind kind, String name, Form form, List<String> warnings,
            @Nullable String existing) {
        List<String> all = new ArrayList<>(warnings);
        if (existing != null && !existing.strip().equals(form.script().strip())) {
            all.add(name.isEmpty() ? "登録すると、いまの名前のないスタブと置き換わります" : "登録すると、いまの同じ名前のスタブと置き換わります");
        }
        return new ProposedStub.Form(kind, name.isEmpty() ? null : name, form.script(), form.notes(), all);
    }

    /**
     * スクリプトを作る。
     *
     * <p>ほかの処理に記録した値が紛れ込まないよう、できるだけ、記録と同じ引数のときだけ結果を返す形にする。1つのリクエストの中の、
     * 同じメソッドの呼出しは、すべて1つにまとめる。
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
        RequestValues request = new RequestValues(record, calls);
        ArgumentKeys keys = new ArgumentKeys(MethodSelection.resolvedParameterTypes(method, type), request, calls,
                counterpart, uniform);
        Map<List<ValueSnapshot>, Outcome> outcomes = new LinkedHashMap<>();
        calls.forEach(each -> outcomes.putIfAbsent(keys.values(each), Outcome.of(each)));

        List<String> notes = new ArrayList<>();
        if (record.truncated()) {
            notes.add("呼出しが多すぎて途中から記録していないので、後の呼出しとは結果が違うかもしれません");
        }
        notes.addAll(sideEffects(calls));
        Material material = new Material(
                "// 記録 #%d の %s と同じ結果にする".formatted(record.number(), MethodNotation.shortened(method)), notes, code,
                calls, uniform, keys, outcomes);
        String obstacle = keys.isEmpty() ? "条件にできる引数がない"
                : uniform && outcomes.size() > MAX_BRANCHES ? "引数の組が %d ある".formatted(outcomes.size()) : null;
        return new StubScript(className, call.target().method(),
                obstacle == null ? conditional(material, request, returnType) : null, unconditional(material, obstacle));
    }

    /** 記録と同じ引数のときだけ結果を返す形を作る。 */
    private Conditional conditional(Material material, RequestValues request, MethodParameter returnType) {
        List<CallRecord> calls = material.calls();
        ArgumentKeys keys = material.keys();
        Map<List<ValueSnapshot>, Outcome> outcomes = material.outcomes();
        Set<String> notes = new LinkedHashSet<>(material.notes());
        notes.addAll(keys.notes());
        if (!material.uniform()) {
            notes.addAll(keys.doubts());
            if (calls.stream().anyMatch(each -> !Outcome.of(each).equals(outcomes.get(keys.values(each))))) {
                notes.add("引数で区別できない呼出しに、結果の違うものがあります。そのうちの1つの結果を返します");
            }
        }
        Outcome requested = Outcome.of(calls.getFirst());
        String body = branches(outcomes, keys,
                outcome -> outcome.equals(requested) ? material.code() : results.write(outcome, returnType), notes);
        List<String> comments = Stream.concat(keys.unused().stream(), keys.used().stream()).toList();
        // どの呼出しから作っても同じ名前になるよう、呼び出した順にする。
        List<List<ValueSnapshot>> sets = calls.stream().sorted(Comparator.comparingInt(CallRecord::index))
                .map(keys::values).distinct().toList();
        String warning = request.sharedWarning(this::parameterName);
        return new Conditional(StubNames.of(sets), compose(material.title(), notes, comments, body),
                warning == null ? List.of() : List.of(warning));
    }

    /**
     * 引数によらず、いつも結果を返す形を作る。
     *
     * @param obstacle 条件を付けられない理由。付けられるなら null
     */
    private static Form unconditional(Material material, @Nullable String obstacle) {
        List<CallRecord> calls = material.calls();
        Set<String> notes = new LinkedHashSet<>(material.notes());
        if (!material.uniform()) {
            notes.add("同じメソッドが %d 回呼ばれ、結果が違いますが、%sどの呼出しにも、この結果を返します"
                    .formatted(calls.size(), obstacle == null ? "" : "引数では区別できません。"));
        }
        notes.addAll(material.code().notes());
        List<String> comments = new ArrayList<>();
        // 条件を付けた形があれば、条件に含めなかった引数は、そちらに書く。
        if (obstacle != null && !calls.getFirst().argumentValues().isEmpty()) {
            comments.addAll(material.keys().unused());
            comments.add(obstacle + "ので、引数によらず、いつもこの結果を返します");
        }
        return compose(material.title(), notes, comments, material.code().script());
    }

    /** 元の処理が、引数のオブジェクトを書き換えること。採番した番号を入れる処理などで、スタブにすると、番号のないまま先へ進む。 */
    private static List<String> sideEffects(List<CallRecord> calls) {
        Map<Integer, Set<String>> items = new TreeMap<>();
        calls.stream().flatMap(call -> call.argumentChanges().stream()).forEach(change -> items
                .computeIfAbsent(change.position(), _ -> new LinkedHashSet<>()).add(change.item()));
        return items.entrySet().stream().map(entry -> "arg%d の %s は、元の処理が書き換えますが、このスタブでは書き換えません"
                .formatted(entry.getKey(), String.join("、", entry.getValue()))).toList();
    }

    /** コンパイル時に名前を残していなければ、分からない。 */
    private @Nullable String parameterName(CallTarget target, int position) {
        try {
            Parameter parameter = MethodResolver.resolve(classResolver.resolve(target.className()), target.method())
                    .getParameters()[position];
            return parameter.isNamePresent() ? parameter.getName() : null;
        } catch (RuntimeException | LinkageError e) {
            return null;
        }
    }

    /**
     * スクリプトの全体を作る。
     *
     * @param comments 応答には含めず、スクリプトだけに書くもの。{@code notes} にもあれば書かない
     */
    private static Form compose(String title, Set<String> notes, List<String> comments, String body) {
        List<String> lines = limit(notes);
        return new Form(Stream.of(Stream.of(title), lines.stream().map(note -> "// 注意: " + note),
                comments.stream().filter(comment -> !notes.contains(comment))
                        .map(comment -> "// " + singleLine(comment)),
                Stream.of(body)).flatMap(Function.identity()).collect(Collectors.joining("\n")), lines);
    }

    /**
     * 引数で分ける。同じ結果になる引数の組は、1つの条件にまとめる。
     *
     * @param notes 記録と同じにならない点を加える先
     */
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
        return ConditionalScript.of(branches);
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

    private static String singleLine(String note) {
        return singleLine(note, MAX_NOTE);
    }

    /** コメントから抜け出してコードとして動くことのないよう、改行などを空白にする。長ければ切る。 */
    static String singleLine(String text, int limit) {
        StringBuilder line = new StringBuilder();
        text.codePoints().limit(limit)
                .forEach(c -> line.appendCodePoint(ScriptWriter.isInvisible(c) ? ' ' : c));
        return text.codePointCount(0, text.length()) > limit ? line.append('…').toString() : line.toString();
    }
}