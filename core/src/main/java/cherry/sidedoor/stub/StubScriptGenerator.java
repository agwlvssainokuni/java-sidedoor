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
import java.util.Collection;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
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
import tools.jackson.databind.exc.UnrecognizedPropertyException;

/**
 * 記録した呼出しと同じ結果になる、スタブのスクリプトを作る。
 *
 * <p>値を組み立てられるかは、クラスの作りによる。そこで、作ったスクリプトをその場で評価し、スタブと同じ方法で戻り値の型へ変換して、
 * 記録した値と比べる。
 */
public class StubScriptGenerator {

    /** 引数で分ける数の上限。 */
    private static final int MAX_BRANCHES = 50;

    private static final int MAX_NOTES = 10;

    private static final int MAX_NOTE = 300;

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
     * @param code 式。例外を投げるときは文
     * @param thrown 例外を投げるか
     * @param failed 評価や変換ができないか
     * @param notes 記録と違う点
     */
    private record Code(String code, boolean thrown, boolean failed, List<String> notes) {

        boolean isExact() {
            return !failed && notes.isEmpty();
        }

        /** 関数の中の文。 */
        String statement() {
            return thrown ? code : "return " + code;
        }

        /** 値がスクリプトの値になる文。オブジェクトリテラルは、ブロックとみなされないよう括弧で囲む。 */
        String script() {
            return code.startsWith("{") ? "(" + code + ")" : code;
        }
    }

    /**
     * スクリプトを作る。登録はしない。
     *
     * <p>同じメソッドが何度も呼ばれ、結果が違うときは、引数で分ける。スタブはメソッドごとに1つしか登録できないためである。
     *
     * @param call {@code record} の中の呼出し
     */
    public StubScript generate(RequestRecord record, CallRecord call) {
        String reason = Outcome.of(call).unavailable();
        if (reason != null) {
            throw new SidedoorException(ErrorCode.SCRIPT_UNAVAILABLE,
                    "この呼出しの結果からは、スクリプトを作れません: " + reason);
        }
        String className = call.target().className();
        Class<?> type = classResolver.resolve(className);
        Method method = MethodResolver.resolve(type, call.target().method());
        MethodParameter returnType = new MethodParameter(method, -1).withContainingClass(type);

        Set<String> notes = new LinkedHashSet<>();
        if (record.truncated()) {
            notes.add("呼出しが多すぎて途中から記録していないので、後の呼出しとは結果が違うかもしれません");
        }
        List<CallRecord> calls = record.calls().stream().filter(each -> each.target().equals(call.target())).toList();
        String body;
        if (calls.stream().map(Outcome::of).distinct().count() == 1) {
            body = write(Outcome.of(call), returnType, 0, notes).script();
        } else {
            body = branches(calls, call, returnType, notes);
        }
        List<String> lines = limit(notes);
        String title = "// 記録 #%d の %s と同じ結果にする".formatted(record.id(), MethodNotation.shortened(method));
        String script = Stream.of(Stream.of(title), lines.stream().map(note -> "// 注意: " + note), Stream.of(body))
                .flatMap(Function.identity()).collect(Collectors.joining("\n"));
        return new StubScript(className, call.target().method(), script, lines);
    }

    private String branches(List<CallRecord> calls, CallRecord requested, MethodParameter returnType,
            Set<String> notes) {
        List<Integer> positions = distinguishing(calls);
        if (positions.isEmpty()) {
            notes.add("同じメソッドが %d 回呼ばれ、結果が違いますが、引数では区別できません。どの呼出しにも、この結果を返します"
                    .formatted(calls.size()));
            return write(Outcome.of(requested), returnType, 0, notes).script();
        }
        noteUnreliable(calls, positions, notes);
        Function<CallRecord, List<ValueSnapshot>> key = call -> positions.stream().map(call.argumentValues()::get)
                .toList();
        Map<List<ValueSnapshot>, Outcome> outcomes = new LinkedHashMap<>();
        outcomes.put(key.apply(requested), Outcome.of(requested));
        for (CallRecord call : calls) {
            Outcome outcome = Outcome.of(call);
            Outcome chosen = outcomes.putIfAbsent(key.apply(call), outcome);
            if (chosen != null && !chosen.equals(outcome)) {
                notes.add("引数で区別できない呼出しに、結果の違うものがあります。そのうちの1つの結果を返します");
            }
        }
        if (outcomes.size() > MAX_BRANCHES) {
            notes.add("引数の組が %d あるので、%d だけを書いています。ほかの引数では、元の処理を行います"
                    .formatted(outcomes.size(), MAX_BRANCHES));
        }
        List<String> lines = new ArrayList<>();
        lines.add("const recorded = () => {");
        outcomes.entrySet().stream().limit(MAX_BRANCHES).forEach(entry -> {
            String reason = entry.getValue().unavailable();
            if (reason != null) {
                notes.add("結果を写せなかった呼出しがあります(%s)。その引数では、元の処理を行います".formatted(reason));
                return;
            }
            String condition = IntStream.range(0, positions.size())
                    .mapToObj(i -> ScriptWriter.condition("arg" + positions.get(i), entry.getKey().get(i)))
                    .collect(Collectors.joining(" && "));
            lines.add("  if (%s) %s".formatted(condition,
                    write(entry.getValue(), returnType, 2, notes).statement()));
        });
        lines.add("  return proceed()  // 記録にない引数では、元の処理を行う");
        lines.add("}");
        lines.add("recorded()");
        return String.join("\n", lines);
    }

    /** 引数で正しく分けられないことがあれば、注意に加える。 */
    private static void noteUnreliable(List<CallRecord> calls, List<Integer> positions, Set<String> notes) {
        for (int i = 0; i < calls.getFirst().argumentValues().size(); i++) {
            int position = i;
            List<ValueSnapshot> values = calls.stream().map(call -> call.argumentValues().get(position)).toList();
            if (values.stream().anyMatch(Omitted.class::isInstance)) {
                notes.add("arg%d は、写せない値なので、条件に含めていません".formatted(i));
            } else if (positions.contains(i) && values.stream().filter(Scalar.class::isInstance)
                    .map(value -> ((Scalar) value).type()).distinct().count() > 1) {
                notes.add("arg%d の型が呼出しによって違うので、正しく分けられないことがあります".formatted(i));
            }
        }
    }

    /** どの呼出しでも写せていて、呼出しによって値の違う引数の位置。 */
    private static List<Integer> distinguishing(List<CallRecord> calls) {
        return IntStream.range(0, calls.getFirst().argumentValues().size())
                .filter(i -> {
                    List<ValueSnapshot> values = calls.stream().map(call -> call.argumentValues().get(i)).toList();
                    return values.stream().noneMatch(Omitted.class::isInstance)
                            && values.stream().distinct().count() > 1;
                }).boxed().toList();
    }

    private Code write(Outcome outcome, MethodParameter returnType, int indent, Collection<String> notes) {
        ThrownException exception = outcome.exception();
        ValueSnapshot snapshot = outcome.snapshot();
        Code code;
        if (exception != null) {
            code = throwing(exception, snapshot);
        } else if (snapshot != null) {
            code = returning(snapshot, returnType, indent);
        } else {
            code = new Code("undefined", false, false, List.of());
        }
        notes.addAll(code.notes());
        return code;
    }

    /** 人が直しやすい簡潔な形を先に試し、記録と違えば、標準の型の値を Java の型で書いた形も試す。 */
    private Code returning(ValueSnapshot value, MethodParameter returnType, int indent) {
        Code simple = returning(value, returnType, indent, false);
        return simple.isExact() ? simple : better(simple, returning(value, returnType, indent, true));
    }

    private static Code better(Code first, Code second) {
        return Stream.of(first, second)
                .min(Comparator.comparing(Code::failed).thenComparingInt(code -> code.notes().size())).orElseThrow();
    }

    private Code returning(ValueSnapshot value, MethodParameter returnType, int indent, boolean explicit) {
        Set<Property> excluded = new HashSet<>();
        while (true) {
            ScriptWriter writer = new ScriptWriter(explicit, Set.copyOf(excluded));
            String code = writer.write(value, indent);
            try {
                Object made = valueConverter.convert(scriptEvaluator.evaluate("(" + code + ")").value(), returnType);
                return new Code(code, false, false,
                        SnapshotDifferences.of(value, ValueSnapshot.of(made), writer));
            } catch (Throwable e) { // 対象アプリのコンストラクタや setter は、何を投げるか分からない。
                // setter も getter もない項目などは、除けば作れる。
                Property unknown = unknownProperty(e);
                if (unknown == null || !excluded.add(unknown)) {
                    return new Code(code, false, true, List.of("このままでは戻り値にできません: " + describe(e)));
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
                return new Code(code, true, false, differences(exception, contents, thrown));
            }
            problem = describe(e);
        } catch (Throwable e) { // 対象アプリの例外は、メッセージを得るだけで失敗することがある。
            problem = describe(e);
        }
        return new Code(code, true, true, List.of("このままでは同じ例外を投げられません: " + problem));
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
