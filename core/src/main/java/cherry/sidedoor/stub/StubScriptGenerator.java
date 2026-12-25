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

package cherry.sidedoor.stub;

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
import java.util.stream.IntStream;
import java.util.stream.Stream;

import org.jspecify.annotations.Nullable;
import org.springframework.core.MethodParameter;

import cherry.sidedoor.ErrorCode;
import cherry.sidedoor.SidedoorException;
import cherry.sidedoor.record.CallRecord;
import cherry.sidedoor.record.RequestRecord;
import cherry.sidedoor.record.ThrownException;
import cherry.sidedoor.record.ValueSnapshot;
import cherry.sidedoor.record.ValueSnapshot.Omitted;
import cherry.sidedoor.record.ValueSnapshot.Scalar;
import cherry.sidedoor.resolve.ClassResolver;
import cherry.sidedoor.resolve.MethodNotation;
import cherry.sidedoor.resolve.MethodResolver;
import cherry.sidedoor.script.ScriptEvaluator;
import cherry.sidedoor.script.ScriptException;
import cherry.sidedoor.script.ValueConverter;
import cherry.sidedoor.stub.ScriptWriter.Property;
import cherry.sidedoor.stub.StubScript.Form;
import tools.jackson.databind.exc.UnrecognizedPropertyException;

/**
 * 記録した呼出しと同じ結果になる、スタブのスクリプトを作る。
 *
 * <p>値を組み立てられるかは、クラスの作りによる。そこで、作ったスクリプトをその場で評価し、スタブと同じ方法で戻り値の型へ変換して、
 * 記録した値と比べる。
 */
public class StubScriptGenerator {

    /** 条件に書く、引数の組の数の上限。 */
    private static final int MAX_BRANCHES = 50;

    private static final int MAX_NOTES = 10;

    private static final int MAX_NOTE = 300;

    /** 引数で分ける文の字下げ。 */
    private static final int BRANCH_INDENT = 2;

    private static final String UNREADABLE = "arg%d は、写せない値なので、条件に含めていません";

    private final ClassResolver classResolver;

    private final ScriptEvaluator scriptEvaluator;

    private final ValueConverter valueConverter;

    public StubScriptGenerator(ClassResolver classResolver, ScriptEvaluator scriptEvaluator,
            ValueConverter valueConverter) {
        this.classResolver = classResolver;
        this.scriptEvaluator = scriptEvaluator;
        this.valueConverter = valueConverter;
    }

    /**
     * 呼出しの結果。戻り値のないメソッドが正常に戻ったときは、どちらも null。
     *
     * @param snapshot {@code exception} があれば、その例外のメッセージのほかの内容。なければ戻り値
     */
    private record Outcome(@Nullable ValueSnapshot snapshot, @Nullable ThrownException exception) {

        static Outcome of(CallRecord call) {
            return new Outcome(call.snapshot(), call.exception());
        }

        /** 写せなかったので、同じ結果にできない理由。同じ結果にできるなら null。 */
        @Nullable String unavailable() {
            return exception == null && snapshot instanceof Omitted(var reason) ? reason : null;
        }
    }

    /**
     * 結果を表す JavaScript。
     *
     * @param text 字下げに合わせて、式にする。例外を投げるときは文
     * @param thrown 例外を投げるか
     * @param failed 評価や変換ができないか
     * @param notes 記録と違う点
     */
    private record Code(IntFunction<String> text, boolean thrown, boolean failed, List<String> notes) {

        boolean isExact() {
            return !failed && notes.isEmpty();
        }

        /** 引数で分けるときの文。 */
        String statement() {
            String code = text.apply(BRANCH_INDENT);
            return thrown ? code : "return " + code;
        }

        /** 値がスクリプトの値になる文。オブジェクトリテラルは、ブロックとみなされないよう括弧で囲む。 */
        String script() {
            String code = text.apply(0);
            return code.startsWith("{") ? "(" + code + ")" : code;
        }
    }

    /**
     * スクリプトを作る。登録はしない。
     *
     * <p>ほかの処理に記録した値が紛れ込まないよう、できるだけ、記録と同じ引数のときだけ結果を返す形にする。同じメソッドの
     * 呼出しは、すべて1つにまとめる。スタブはメソッドごとに1つしか登録できないためである。
     *
     * @param call {@code record} の中の呼出し
     * @param counterpart 比べた相手の、同じメソッドの呼出し。値の違う引数は、毎回変わるとみなして条件に含めない
     */
    public StubScript generate(RequestRecord record, CallRecord call, @Nullable CallRecord counterpart) {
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
        Code code = write(requested, returnType);

        // 要求された呼出しを先頭にする。
        List<CallRecord> calls = Stream.concat(Stream.of(call), record.calls().stream()
                .filter(each -> each.index() != call.index() && each.target().equals(call.target()))).toList();
        boolean uniform = calls.stream().map(Outcome::of).distinct().count() == 1;
        List<String> comments = new ArrayList<>();
        List<Integer> positions = usable(calls, counterpart, comments);
        Map<List<ValueSnapshot>, Outcome> outcomes = new LinkedHashMap<>();
        calls.forEach(each -> outcomes.putIfAbsent(key(each, positions), Outcome.of(each)));
        boolean conditional = !positions.isEmpty() && (!uniform || outcomes.size() <= MAX_BRANCHES);

        String title = "// 記録 #%d の %s と同じ結果にする".formatted(record.id(), MethodNotation.shortened(method));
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
                comments.add("%sので、引数によらず、いつもこの結果を返します".formatted(positions.isEmpty()
                        ? "条件にできる引数がない" : "引数の組が %d ある".formatted(outcomes.size())));
            }
            Form form = compose(title, unconditionalNotes, comments, code.script());
            return new StubScript(className, call.target().method(), form.script(), form.notes(), false, null);
        }
        if (!uniform) {
            noteUnreliable(calls, positions, outcomes, notes);
        }
        String body = branches(outcomes, positions,
                outcome -> outcome.equals(requested) ? code : write(outcome, returnType), notes);
        Form form = compose(title, notes, comments, body);
        return new StubScript(className, call.target().method(), form.script(), form.notes(), true,
                compose(title, unconditionalNotes, List.of(), code.script()));
    }

    /**
     * スクリプトの全体を作る。
     *
     * @param comments 応答には含めず、スクリプトだけに書くもの
     */
    private static Form compose(String title, Set<String> notes, List<String> comments, String body) {
        List<String> lines = limit(notes);
        return new Form(Stream.of(Stream.of(title), lines.stream().map(note -> "// 注意: " + note),
                comments.stream().filter(comment -> !notes.contains(comment)).map(comment -> "// " + comment),
                Stream.of(body)).flatMap(Function.identity()).collect(Collectors.joining("\n")), lines);
    }

    /**
     * 条件に使う引数の位置を選ぶ。
     *
     * @param comments 使わない引数があれば、理由を加える
     */
    private static List<Integer> usable(List<CallRecord> calls, @Nullable CallRecord counterpart,
            List<String> comments) {
        List<Integer> positions = new ArrayList<>();
        for (int i = 0; i < calls.getFirst().argumentValues().size(); i++) {
            if (values(calls, i).anyMatch(Omitted.class::isInstance)) {
                comments.add(UNREADABLE.formatted(i));
            } else if (counterpart != null && !isSameArgument(calls.getFirst(), counterpart, i)) {
                comments.add("arg%d は、比べた呼出しと値が違うので、条件に含めていません".formatted(i));
            } else {
                positions.add(i);
            }
        }
        return positions;
    }

    private static boolean isSameArgument(CallRecord call, CallRecord counterpart, int position) {
        ValueSnapshot value = counterpart.argumentValues().get(position);
        // 古い記録からは、写しが消えている。
        return value instanceof Omitted
                ? call.arguments().get(position).equals(counterpart.arguments().get(position))
                : call.argumentValues().get(position).equals(value);
    }

    private static Stream<ValueSnapshot> values(List<CallRecord> calls, int position) {
        return calls.stream().map(call -> call.argumentValues().get(position));
    }

    private static List<ValueSnapshot> key(CallRecord call, List<Integer> positions) {
        return positions.stream().map(call.argumentValues()::get).toList();
    }

    /** 結果の違う呼出しを、引数で正しく分けられないことがあれば、注意に加える。 */
    private static void noteUnreliable(List<CallRecord> calls, List<Integer> positions,
            Map<List<ValueSnapshot>, Outcome> outcomes, Set<String> notes) {
        for (int i = 0; i < calls.getFirst().argumentValues().size(); i++) {
            if (values(calls, i).anyMatch(Omitted.class::isInstance)) {
                notes.add(UNREADABLE.formatted(i));
            } else if (positions.contains(i) && values(calls, i).filter(Scalar.class::isInstance)
                    .map(value -> ((Scalar) value).type()).distinct().count() > 1) {
                notes.add("arg%d の型が呼出しによって違うので、正しく分けられないことがあります".formatted(i));
            }
        }
        if (calls.stream().anyMatch(call -> !Outcome.of(call).equals(outcomes.get(key(call, positions))))) {
            notes.add("引数で区別できない呼出しに、結果の違うものがあります。そのうちの1つの結果を返します");
        }
    }

    /** 引数で分ける。同じ結果になる引数の組は、1つの条件にまとめる。 */
    private static String branches(Map<List<ValueSnapshot>, Outcome> outcomes, List<Integer> positions,
            Function<Outcome, Code> write, Set<String> notes) {
        if (outcomes.size() > MAX_BRANCHES) {
            notes.add("引数の組が %d あるので、%d だけを書いています。ほかの引数では、元の処理を行います"
                    .formatted(outcomes.size(), MAX_BRANCHES));
        }
        // 1 と 1L のように、違う値でも同じ条件になることがある。
        Map<Outcome, Set<String>> conditions = outcomes.entrySet().stream().limit(MAX_BRANCHES)
                .collect(Collectors.groupingBy(Map.Entry::getValue, LinkedHashMap::new,
                        Collectors.mapping(entry -> condition(positions, entry.getKey()),
                                Collectors.toCollection(LinkedHashSet::new))));
        List<String> lines = new ArrayList<>();
        lines.add("const recorded = () => {");
        conditions.forEach((outcome, alternatives) -> {
            String reason = outcome.unavailable();
            if (reason != null) {
                notes.add("結果を写せなかった呼出しがあります(%s)。その引数では、元の処理を行います".formatted(reason));
                return;
            }
            Code code = write.apply(outcome);
            notes.addAll(code.notes());
            lines.add("  if (%s) %s".formatted(anyOf(alternatives, positions.size() > 1), code.statement()));
        });
        lines.add("  return proceed()  // 記録にない引数では、元の処理を行う");
        lines.add("}");
        lines.add("recorded()");
        return String.join("\n", lines);
    }

    private static String condition(List<Integer> positions, List<ValueSnapshot> values) {
        return IntStream.range(0, positions.size())
                .mapToObj(i -> ScriptWriter.condition("arg" + positions.get(i), values.get(i)))
                .collect(Collectors.joining(" && "));
    }

    /** @param compound それぞれの条件が、複数の条件からなるか */
    private static String anyOf(Set<String> conditions, boolean compound) {
        List<String> parts = conditions.stream()
                .map(condition -> compound && conditions.size() > 1 ? "(" + condition + ")" : condition).toList();
        String line = String.join(" || ", parts);
        return line.length() <= ScriptWriter.MAX_WIDTH ? line : String.join("\n      || ", parts);
    }

    private Code write(Outcome outcome, MethodParameter returnType) {
        ThrownException exception = outcome.exception();
        ValueSnapshot snapshot = outcome.snapshot();
        if (exception != null) {
            return throwing(exception, snapshot);
        }
        return snapshot == null ? new Code(_ -> "undefined", false, false, List.of())
                : returning(snapshot, returnType);
    }

    /** 人が直しやすい簡潔な形を先に試し、記録と違えば、標準の型の値を Java の型で書いた形も試す。 */
    private Code returning(ValueSnapshot value, MethodParameter returnType) {
        Code simple = returning(value, returnType, false);
        return simple.isExact() ? simple : better(simple, returning(value, returnType, true));
    }

    private static Code better(Code first, Code second) {
        return Stream.of(first, second)
                .min(Comparator.comparing(Code::failed).thenComparingInt(code -> code.notes().size())).orElseThrow();
    }

    private Code returning(ValueSnapshot value, MethodParameter returnType, boolean explicit) {
        Set<Property> excluded = new HashSet<>();
        while (true) {
            ScriptWriter writer = new ScriptWriter(explicit, Set.copyOf(excluded));
            IntFunction<String> text = indent -> writer.write(value, indent);
            String code = "(" + text.apply(0) + ")";
            try {
                Object made = valueConverter.convert(scriptEvaluator.evaluate(code).value(), returnType);
                return new Code(text, false, false,
                        SnapshotDifferences.of(value, ValueSnapshot.of(made), writer));
            } catch (Throwable e) { // 対象アプリのコンストラクタや setter は、何を投げるか分からない。
                // setter も getter もない項目などは、除けば作れる。
                Property unknown = unknownProperty(e);
                if (unknown == null || !excluded.add(unknown)) {
                    return new Code(text, false, true, List.of("このままでは戻り値にできません: " + describe(e)));
                }
            }
        }
    }

    private static @Nullable Property unknownProperty(Throwable e) {
        for (Throwable cause = e; cause != null; cause = cause.getCause()) {
            if (cause instanceof UnrecognizedPropertyException unknown) {
                return new Property(unknown.getReferringClass(), unknown.getPropertyName());
            }
        }
        return null;
    }

    private static String describe(Throwable e) {
        try {
            String message = e.getMessage();
            return message == null ? e.getClass().getName() : message;
        } catch (RuntimeException failure) {
            return e.getClass().getName();
        }
    }

    /** よくあるコンストラクタを順に試す。 */
    private Code throwing(ThrownException exception, @Nullable ValueSnapshot contents) {
        String message = exception.message() == null ? "" : ScriptWriter.quote(exception.message());
        List<Code> codes = new ArrayList<>();
        for (String arguments : message.isEmpty() ? List.of("", "null") : List.of(message, message + ", null", "")) {
            Code code = throwing(exception, contents, arguments);
            if (code.isExact()) {
                return code;
            }
            codes.add(code);
        }
        return codes.stream().reduce(StubScriptGenerator::better).orElseThrow();
    }

    private Code throwing(ThrownException exception, @Nullable ValueSnapshot contents, String arguments) {
        String code = "throw new (Java.type(%s))(%s)".formatted(ScriptWriter.quote(exception.type()), arguments);
        String problem;
        try {
            scriptEvaluator.evaluate(code);
            problem = "例外になりません";
        } catch (ScriptException e) {
            Throwable thrown = e.hostException();
            if (thrown != null && thrown.getClass().getName().equals(exception.type())) {
                return new Code(_ -> code, true, false, differences(exception, contents, thrown));
            }
            problem = describe(e);
        } catch (Throwable e) { // 対象アプリの例外は、メッセージを得るだけで失敗することがある。
            problem = describe(e);
        }
        return new Code(_ -> code, true, true, List.of("このままでは同じ例外を投げられません: " + problem));
    }

    private static List<String> differences(ThrownException exception, @Nullable ValueSnapshot contents,
            Throwable made) {
        List<String> notes = new ArrayList<>();
        if (exception.isMessageCut() || !exception.equals(ThrownException.of(made))) {
            notes.add("例外のメッセージが違います");
        }
        if (contents instanceof Omitted(var reason)) {
            notes.add("例外の、メッセージのほかの内容は確かめていません(" + reason + ")");
        } else if (contents != null) {
            SnapshotDifferences.of(contents, ValueSnapshot.ofThrown(made), new ScriptWriter(false, Set.of()))
                    .forEach(note -> notes.add("例外の " + note));
        }
        return notes;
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
