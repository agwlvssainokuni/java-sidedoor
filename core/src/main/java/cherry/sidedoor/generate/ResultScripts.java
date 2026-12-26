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

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.function.IntFunction;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import org.jspecify.annotations.Nullable;
import org.springframework.core.MethodParameter;

import cherry.sidedoor.generate.ScriptWriter.Property;
import cherry.sidedoor.record.CallRecord;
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
 * 1つの結果(値か例外)を表す JavaScript の式を作る。
 *
 * <p>値を組み立てられるかは、クラスの作りによる。そこで、いくつかの書き方で式を作って、その場で評価し、スタブと同じ方法で
 * 戻り値の型へ変換して、記録した値と比べる。そして、記録に最も近いものを選ぶ。入口は {@link #write} である。
 * どの呼出しの結果をどう組み合わせるかは、{@link StubScriptGenerator} が決める。
 */
final class ResultScripts {

    /** 記録に近いほうを小さいとする。 */
    private static final Comparator<Code> QUALITY = Comparator.comparing(Code::failed)
            .thenComparingInt(code -> code.notes().size());

    /** {@code make} を使うクラスを絞るために試す、クラスの数の上限。1つずつ、作り直して確かめるため。 */
    private static final int MAX_SIMPLIFIED_TYPES = 20;

    private final ScriptEvaluator scriptEvaluator;

    private final ValueConverter valueConverter;

    ResultScripts(ScriptEvaluator scriptEvaluator, ValueConverter valueConverter) {
        this.scriptEvaluator = scriptEvaluator;
        this.valueConverter = valueConverter;
    }

    /**
     * 呼出しの結果。戻り値のないメソッドが正常に戻ったときは、どちらも null。
     *
     * @param snapshot {@code exception} があれば、その例外のメッセージのほかの内容。なければ戻り値
     */
    record Outcome(@Nullable ValueSnapshot snapshot, @Nullable ThrownException exception) {

        static Outcome of(CallRecord call) {
            return new Outcome(call.snapshot(), call.exception());
        }

        /** 写せなかったので、同じ結果にできない理由。同じ結果にできるなら null。 */
        @Nullable String unavailable() {
            return exception == null && snapshot instanceof Omitted omitted ? omitted.reason() : null;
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
    record Code(IntFunction<String> text, boolean thrown, boolean failed, List<String> notes) {

        boolean isExact() {
            return !failed && notes.isEmpty();
        }

        /** 引数で分けるときの文。 */
        String statement() {
            String code = text.apply(ConditionalScript.INDENT);
            return thrown ? code : "return " + code;
        }

        /** 値がスクリプトの値になる文。オブジェクトリテラルは、ブロックとみなされないよう括弧で囲む。 */
        String script() {
            String code = text.apply(0);
            return code.startsWith("{") ? "(" + code + ")" : code;
        }
    }

    /**
     * 結果を表す式と、記録と違う点を作る。評価や変換ができなくても、例外にはせず、{@link Code#failed()} で示す。
     *
     * @param returnType 戻り値の型。例外のときは使わない
     */
    Code write(Outcome outcome, MethodParameter returnType) {
        ThrownException exception = outcome.exception();
        ValueSnapshot snapshot = outcome.snapshot();
        if (exception != null) {
            return throwing(exception, snapshot);
        }
        return snapshot == null ? new Code(_ -> "undefined", false, false, List.of())
                : returning(snapshot, returnType);
    }

    /**
     * 人が直しやすい簡潔な形を先に試し、記録と違えば、標準の型の値を Java の型で書いた形も試す。それでも違えば、
     * {@code make} で、項目へ直に値を入れて作る。
     */
    private Code returning(ValueSnapshot value, MethodParameter returnType) {
        Code simple = returning(value, returnType, false, Set.of());
        if (simple.isExact()) {
            return simple;
        }
        Code best = better(simple, returning(value, returnType, true, Set.of()));
        Set<Class<?>> types = new LinkedHashSet<>();
        collectTypes(value, types);
        for (boolean explicit : types.isEmpty() ? new boolean[0] : new boolean[] { false, true }) {
            if (best.isExact()) {
                return best;
            }
            Code direct = returning(value, returnType, explicit, types);
            if (QUALITY.compare(direct, best) < 0) {
                best = simplify(direct, value, returnType, explicit, types);
            }
        }
        return best;
    }

    /** {@code make} がなくても同じ結果になるクラスは、使わない形にする。 */
    private Code simplify(Code direct, ValueSnapshot value, MethodParameter returnType, boolean explicit,
            Set<Class<?>> types) {
        Code best = direct;
        Set<Class<?>> needed = new LinkedHashSet<>(types);
        for (Class<?> type : types.size() > MAX_SIMPLIFIED_TYPES ? Set.<Class<?>>of() : types) {
            Set<Class<?>> rest = needed.stream().filter(each -> each != type).collect(Collectors.toSet());
            Code code = returning(value, returnType, explicit, rest);
            if (QUALITY.compare(code, best) <= 0) {
                needed.remove(type);
                best = code;
            }
        }
        return best;
    }

    /** オブジェクトのクラスを、外側から順に集める。 */
    private static void collectTypes(ValueSnapshot value, Set<Class<?>> types) {
        switch (value) {
            case Fields(var type, var values) -> {
                types.add(type);
                values.values().forEach(each -> collectTypes(each, types));
            }
            case OptionalValue(var _, var content) when content != null -> collectTypes(content, types);
            case Items(var _, var items) -> items.forEach(each -> collectTypes(each, types));
            case Entries entries -> entries.entries().forEach(entry -> {
                collectTypes(entry.key(), types);
                collectTypes(entry.value(), types);
            });
            default -> {
            }
        }
    }

    private static Code better(Code first, Code second) {
        return Stream.of(first, second).min(QUALITY).orElseThrow();
    }

    private Code returning(ValueSnapshot value, MethodParameter returnType, boolean explicit, Set<Class<?>> direct) {
        Set<Property> excluded = new HashSet<>();
        while (true) {
            ScriptWriter writer = new ScriptWriter(explicit, Set.copyOf(excluded), direct);
            IntFunction<String> text = indent -> writer.write(value, indent);
            String code = "(" + text.apply(0) + ")";
            try {
                Object result = valueConverter.convert(scriptEvaluator.evaluate(code).value(), returnType);
                return new Code(text, false, false,
                        SnapshotDifferences.of(value, ValueSnapshot.of(result), writer));
            } catch (Throwable e) { // 対象アプリのコンストラクタや setter は、何を投げるか分からない。
                // setter も getter もない項目などは、除けば作れる。
                Property unknown = unknownProperty(e);
                if (unknown == null || !excluded.add(unknown)) {
                    return new Code(text, false, true,
                            Stream.concat(Stream.of("このままでは戻り値にできません: " + describe(e)),
                                    SnapshotDifferences.omissions(value).stream()).toList());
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
        return codes.stream().reduce(ResultScripts::better).orElseThrow();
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
        if (contents instanceof Omitted omitted) {
            notes.add("例外の、メッセージのほかの内容は確かめていません(" + omitted.reason() + ")");
        } else if (contents != null) {
            SnapshotDifferences.of(contents, ValueSnapshot.ofThrown(made), new ScriptWriter(false, Set.of(), Set.of()))
                    .forEach(note -> notes.add("例外の " + note));
        }
        return notes;
    }
}
