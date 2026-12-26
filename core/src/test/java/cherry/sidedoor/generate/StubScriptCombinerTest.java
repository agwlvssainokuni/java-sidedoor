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

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;
import static org.mockito.Mockito.mock;

import java.lang.reflect.Method;
import java.math.BigDecimal;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import java.util.stream.Stream;

import org.aspectj.lang.ProceedingJoinPoint;
import org.aspectj.lang.annotation.Around;
import org.aspectj.lang.annotation.Aspect;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.aop.aspectj.annotation.AspectJProxyFactory;
import org.springframework.context.ApplicationContext;

import cherry.sidedoor.generate.StubScript.Form;
import cherry.sidedoor.record.CallRecorder;
import cherry.sidedoor.record.CallRecording;
import cherry.sidedoor.record.CallTarget;
import cherry.sidedoor.record.RequestRecord;
import cherry.sidedoor.record.RequestRecording;
import cherry.sidedoor.resolve.ClassResolver;
import cherry.sidedoor.resolve.MethodNotation;
import cherry.sidedoor.script.ScriptEvaluator;
import cherry.sidedoor.script.ValueConverter;
import cherry.sidedoor.stub.StubInterception;
import cherry.sidedoor.stub.StubRegistry;
import cherry.sidedoor.generate.StubScriptGeneratorTest.Slip;
import cherry.sidedoor.value.ValueSnapshot;

/** 登録済みのスクリプトへの書き足し。実際に登録して、どの引数でも正しく動くことを確かめる。 */
class StubScriptCombinerTest {

    static class Samples {

        String lookup(@Nullable Object key) {
            return "元の処理: " + key;
        }

        String enter(Slip slip) {
            return "元の処理: " + slip.slipNo();
        }

        List<String> names(String key) {
            return List.of("元の処理", key);
        }

        void accept(String key) {
            throw new IllegalStateException("元の処理: " + key);
        }
    }

    @Aspect
    static class StubAspect {

        private final StubInterception stubs;

        StubAspect(StubInterception stubs) {
            this.stubs = stubs;
        }

        @Around("execution(* cherry.sidedoor.generate.StubScriptCombinerTest.Samples.*(..))")
        public Object around(ProceedingJoinPoint pjp) throws Throwable {
            return stubs.around(pjp);
        }
    }

    private static final String CLASS_NAME = Samples.class.getName();

    private final ClassResolver classResolver = new ClassResolver(getClass().getClassLoader());

    private final ScriptEvaluator scriptEvaluator = new ScriptEvaluator(mock(ApplicationContext.class),
            getClass().getClassLoader());

    private final ValueConverter valueConverter = new ValueConverter(getClass().getClassLoader());

    private final StubRegistry registry = new StubRegistry(classResolver, scriptEvaluator);

    private final StubScriptGenerator generator = new StubScriptGenerator(classResolver, scriptEvaluator,
            valueConverter);

    private final Samples samples = samples();

    private final CallRecorder recorder = new CallRecorder();

    private RequestRecording recording = recorder.start("GET /");

    private Samples samples() {
        AspectJProxyFactory factory = new AspectJProxyFactory(new Samples());
        factory.setProxyTargetClass(true);
        factory.addAspect(new StubAspect(new StubInterception(registry, scriptEvaluator, valueConverter)));
        return factory.getProxy();
    }

    private CallRecording start(String name, @Nullable Object... arguments) {
        Method method = Stream.of(Samples.class.getDeclaredMethods()).filter(each -> each.getName().equals(name))
                .findFirst().orElseThrow();
        CallRecording call = recording.start(new CallTarget(CLASS_NAME, MethodNotation.canonical(method)), "",
                method.getReturnType() == void.class, false, null, arguments);
        assertThat(call).isNotNull();
        return call;
    }

    /** ここまでに記録した最初の呼出しから、スクリプトを作る。 */
    private StubScript make() {
        recorder.finish(recording, 200);
        recording = recorder.start("GET /");
        RequestRecord record = recorder.records().getFirst();
        return generator.generate(record, record.calls().getFirst(), null);
    }

    private StubScript lookup(@Nullable Object key, @Nullable String result) {
        start("lookup", key).returned(result);
        return make();
    }

    private void register(String method, String script) {
        registry.register(CLASS_NAME, method, script);
    }

    private void register(StubScript made) {
        register(made.method(), made.script());
    }

    /** 登録済みのスクリプトに書き足して、登録する。 */
    private String combine(StubScript made) {
        Form combined = generator.combine(made, registry.get(CLASS_NAME, made.method()).script());
        assertThat(combined).isNotNull();
        register(made.method(), combined.script());
        return combined.script();
    }

    /** 引数で分ける文の数。 */
    private static long branches(String script) {
        return script.lines().filter(line -> line.startsWith("  if (")).count();
    }

    @Test
    void 書き足すと先に登録した引数の分も効きほかの引数では元の処理を行う() {
        register(lookup("a", "1"));
        assertThat(combine(lookup("b", "2"))).isEqualTo("""
                // 記録 #1 の lookup(Object) と同じ結果にする
                // 記録 #2 の lookup(Object) と同じ結果にする
                const recorded = () => {
                  if (arg0 === "b") return "2"
                  if (arg0 === "a") return "1"
                  return proceed()  // 記録にない引数では、元の処理を行う
                }
                recorded()""");
        combine(lookup("c", null));
        assertThat(samples.lookup("a")).isEqualTo("1");
        assertThat(samples.lookup("b")).isEqualTo("2");
        assertThat(samples.lookup("c")).isNull();
        assertThat(samples.lookup("d")).isEqualTo("元の処理: d");
    }

    @Test
    void 同じ引数の分を作り直すと新しい結果だけが残る() {
        register(lookup("a", "1"));
        combine(lookup("b", "2"));
        assertThat(combine(lookup("a", "3"))).isEqualTo("""
                // 記録 #1 の lookup(Object) と同じ結果にする
                // 記録 #2 の lookup(Object) と同じ結果にする
                // 記録 #3 の lookup(Object) と同じ結果にする
                const recorded = () => {
                  if (arg0 === "a") return "3"
                  if (arg0 === "b") return "2"
                  return proceed()  // 記録にない引数では、元の処理を行う
                }
                recorded()""");
        assertThat(samples.lookup("a")).isEqualTo("3");
        assertThat(samples.lookup("b")).isEqualTo("2");
    }

    @Test
    void 同じスクリプトを書き足しても変わらず重なるコメントは1つにする() {
        start("enter", new Slip("A1", "C1", 1, BigDecimal.ONE, null)).returned("1");
        StubScript script = make();
        register(script);
        assertThat(combine(script)).isEqualTo(script.script());

        start("enter", new Slip("A2", "C1", 1, BigDecimal.ONE, null)).returned("2");
        assertThat(combine(make())).startsWith("""
                // 記録 #1 の enter(Slip) と同じ結果にする
                // arg0 は、slipNo、customerId、quantity、amount で見分けています
                // 記録 #2 の enter(Slip) と同じ結果にする
                const recorded = () => {
                """);
    }

    /** 長い条件は途中で改行され、どれかに当てはまればよい条件は {@code ||} でつながる。 */
    @Test
    void 複数行の条件と値も書き足せて作り直せば古い分を除く() {
        List<String> values = IntStream.range(0, 20).mapToObj(i -> "名前" + i + "\") return `/*${").toList();
        for (String no : List.of("A1", "A2", "A3")) {
            for (String result : List.of("古い", "新しい")) {
                start("enter", new Slip(no, "お客様".repeat(10), 1, new BigDecimal("1.50"), null)).returned(result + no);
                start("enter", new Slip(no + "-2", "C1", 2, BigDecimal.ONE, null)).returned(result + no);
                start("names", no).returned(Stream.concat(Stream.of(result), values.stream()).toList());
                recorder.finish(recording, 200);
                recording = recorder.start("GET /");
                RequestRecord record = recorder.records().getFirst();
                for (int call : List.of(0, 2)) {
                    StubScript made = generator.generate(record, record.calls().get(call), null);
                    if (registry.find(CLASS_NAME, made.method()) == null) {
                        register(made);
                    } else {
                        combine(made);
                    }
                }
            }
        }
        String enter = registry.get(CLASS_NAME, "enter").script();
        assertThat(enter).contains("\n      || (").doesNotContain("古い");
        assertThat(branches(enter)).isEqualTo(3);
        String names = registry.get(CLASS_NAME, "names").script();
        assertThat(names).contains("return [\n    \"新しい\",\n").doesNotContain("古い");
        assertThat(branches(names)).isEqualTo(3);
        for (String no : List.of("A1", "A2", "A3")) {
            assertThat(samples.enter(new Slip(no, "お客様".repeat(10), 1, new BigDecimal("1.50"), null)))
                    .isEqualTo("新しい" + no);
            assertThat(samples.enter(new Slip(no + "-2", "C1", 2, BigDecimal.ONE, null))).isEqualTo("新しい" + no);
            assertThat(samples.names(no)).hasSize(21).startsWith("新しい", "名前0\") return `/*${");
        }
        assertThat(samples.enter(new Slip("A4", "C1", 1, BigDecimal.ONE, null))).isEqualTo("元の処理: A4");
        assertThat(samples.names("A4")).containsExactly("元の処理", "A4");
    }

    @Test
    void 例外を投げる分と戻り値のない分も書き足せて作り直せば古い分を除く() {
        start("lookup", "a").threw(new IllegalStateException("1"));
        register(make());
        combine(lookup("b", "2"));
        start("lookup", "a").threw(new IllegalArgumentException("3"));
        assertThat(combine(make())).doesNotContain("IllegalStateException");
        assertThat(catchThrowable(() -> samples.lookup("a"))).isInstanceOf(IllegalArgumentException.class)
                .hasMessage("3");
        assertThat(samples.lookup("b")).isEqualTo("2");

        start("accept", "a").returned(null);
        register(make());
        start("accept", "b").threw(new IllegalStateException("だめ"));
        combine(make());
        start("accept", "a").returned(null);
        assertThat(branches(combine(make()))).isEqualTo(2);
        samples.accept("a");
        assertThat(catchThrowable(() -> samples.accept("b"))).hasMessage("だめ");
        assertThat(catchThrowable(() -> samples.accept("c"))).hasMessage("元の処理: c");
    }

    @Test
    void 同じ条件が1つの文にまとまっているときは消さずに新しいほうを先に効かせる() {
        start("lookup", "a").returned("1");
        start("lookup", "b").returned("1");
        register(make());
        assertThat(combine(lookup("a", "2"))).contains("""
                  if (arg0 === "a") return "2"
                  if (arg0 === "a" || arg0 === "b") return "1"
                """);
        assertThat(samples.lookup("a")).isEqualTo("2");
        assertThat(samples.lookup("b")).isEqualTo("1");
    }

    /** どの型の値でも、作った文の範囲を見分けられる。 */
    @ParameterizedTest
    @MethodSource("cherry.sidedoor.generate.StubScriptGeneratorTest#values")
    void 値の書き方によらず作り直せば古い分を除く(String method, @Nullable Object value, String expected) {
        ValueSnapshot snapshot = ValueSnapshot.of(value);
        // make で作る形も含める。
        Set<Class<?>> types = Stream.of(value, StubScriptGeneratorTest.bob()).filter(Objects::nonNull)
                .<Class<?>>map(Object::getClass).collect(Collectors.toSet());
        for (boolean explicit : List.of(false, true)) {
            for (Set<Class<?>> direct : List.of(Set.<Class<?>>of(), types)) {
                String code = new ScriptWriter(explicit, Set.of(), direct).write(snapshot, ConditionalScript.INDENT);
                ConditionalScript script = ConditionalScript
                        .of(List.of(ConditionalScript.branch("arg0 === 1", "return " + code)));
                assertThat(script.with(script)).isEqualTo(script);
            }
        }
    }

    @Test
    void 引数の書き方によらず作り直せば古い分を除く() {
        StubScriptGeneratorTest.keys().forEach(key -> {
            start("lookup", key).returned("1");
            StubScript script = make();
            register(script);
            assertThat(combine(script)).isEqualTo(script.script());
        });
    }

    /** 正規表現の照合でスタックを使い果たすことのないこと。 */
    @Test
    void 大きな値でも作り直せば古い分を除く() {
        start("lookup", "a").returned("\"\\".repeat(5_000));
        StubScript script = make();
        register(script);
        assertThat(combine(script)).isEqualTo(script.script());

        start("names", "a").returned(IntStream.range(0, 900).mapToObj(i -> "名前" + i).toList());
        script = make();
        register(script);
        assertThat(combine(script)).isEqualTo(script.script());

        IntStream.range(0, 50).forEach(i -> start("lookup", "長い引数".repeat(20) + i).returned("1"));
        script = make();
        register(script);
        assertThat(combine(script)).isEqualTo(script.script());
    }

    @Test
    void 人が直した条件や値や最後のreturnを保って書き足す() {
        register("lookup", """
                // 注文 A の分

                // 値は手で直した
                const recorded = () => {
                  const log = () => 1

                  if (String(arg0).startsWith("a")) return {a: 1}.a + "番"
                  if (arg0 === "b") {
                    return "2"
                  }
                  return log() ? "いつも" : proceed()
                }
                recorded()""");
        assertThat(combine(lookup("c", "3"))).isEqualTo("""
                // 注文 A の分

                // 値は手で直した
                // 記録 #1 の lookup(Object) と同じ結果にする
                const recorded = () => {
                  if (arg0 === "c") return "3"
                  const log = () => 1

                  if (String(arg0).startsWith("a")) return {a: 1}.a + "番"
                  if (arg0 === "b") {
                    return "2"
                  }
                  return log() ? "いつも" : proceed()
                }
                recorded()""");
        assertThat(samples.lookup("ab")).isEqualTo("1番");
        assertThat(samples.lookup("b")).isEqualTo("2");
        assertThat(samples.lookup("c")).isEqualTo("3");
        assertThat(samples.lookup("d")).isEqualTo("いつも");
    }

    /** 人が直したところがあるか、どこまでが1つの文かがはっきりしないもの。 */
    @ParameterizedTest
    @ValueSource(strings = {
            "  if (arg0 === \"a\") return \"1\"  // 直した",
            "  if (arg0 === \"a\") return proceed()",
            "  if (arg0 === \"a\") return arg0 + \"1\"",
            "  if (arg0 === \"a\") return {a: arg0}.a",
            "  if (arg0 === \"a\") return '1'",
            "  if (arg0 === \"a\") return \"1\"; else return \"2\"",
            "  if (arg0 === \"a\") return \"1\"\n  else return \"2\"",
            "  if (arg0 === \"a\") return \"1\"\n  // 続き\n    + arg0",
            "  if (arg0 === \"a\") return \"1\"\n  + arg0",
            "  if (arg0 === \"a\") return \"1\"\n  const x = 1",
            "    if (arg0 === \"a\") return \"1\"",
            "  if (arg0 === \"a\")\n    return \"1\"",
            "  if (arg0 === \"a\") { return \"1\" }",
            "  if (!arg0)\n  if (arg0 === \"a\") return \"1\"",
            "  if (!arg0) return \"0\"\n  else\n\n  // 続き\n  if (arg0 === \"a\") return \"1\"",
            "  if (arg0) {\n  if (arg0 === \"a\") return \"1\"\n  }",
            "  /* 使わない\n  if (arg0 === \"a\") return \"1\"\n  if (arg0 === \"b\") return \"1\"\n  */",
            "  const text = `\n  if (arg0 === \"a\") return \"1\"\n  return`" })
    void 人が直したところは同じ条件でも消さない(String lines) {
        String rest = lines + "\n  return proceed()\n}\nrecorded()";
        register("lookup", "const recorded = () => {\n" + rest);
        assertThat(combine(lookup("a", "新しい"))).endsWith("{\n  if (arg0 === \"a\") return \"新しい\"\n" + rest);
        assertThat(samples.lookup("a")).isEqualTo("新しい");
    }

    /** 直したところの近くにあっても、作られたままの文は見分ける。 */
    @ParameterizedTest
    @ValueSource(strings = { "", "  // `手` で直した /* 注文 A の分\n", "\n  const x = \"1\"\n", "  console.log(arg0)\n",
            "  if (arg0 === \"b\") return arg0\n",
            "  if (arg0 === \"b\"\n      && arg0 !== \"c\"\n      && arg0 !== \"d\") return arg0\n" })
    void 人が直したところがあっても作られたままの古い分は除く(String before) {
        String after = "\n  // 残り\n  if (arg0 === \"b\") return \"2\"\n  return 5\n}\nrecorded()";
        register("lookup", "const recorded = () => {\n" + before + "  if (arg0 === \"a\") return \"1\"\n" + after);
        assertThat(combine(lookup("a", "新しい")))
                .endsWith("{\n  if (arg0 === \"a\") return \"新しい\"\n" + before + after);
        assertThat(samples.lookup("a")).isEqualTo("新しい");
    }

    /** セミコロンがないので、括弧などで始まる行は、書き足した文の続きとみなされてしまう。 */
    @ParameterizedTest
    @ValueSource(strings = { "[1].forEach(() => 1)", "// 前置き\n\n  (() => 1)()", "`${arg0}`.trim()", "/a/.test(arg0)",
            "/* 前置き */ (() => 1)()", "-1" })
    void 括弧などで始まる行の前に書き足しても続きにならない(String first) {
        register("lookup", "const recorded = () => {\n  " + first + "\n  return \"いつも\"\n}\nrecorded()");
        combine(lookup("a", "1"));
        assertThat(samples.lookup("a")).isEqualTo("1");
        assertThat(samples.lookup("b")).isEqualTo("いつも");
    }

    @Test
    void 改行の種類と行末の空白が違っても書き足せて古い分を除く() {
        String script = lookup("a", "1").script();
        String expected = """
                const recorded = () => {
                  if (arg0 === "a") return "2"
                  return proceed()  // 記録にない引数では、元の処理を行う
                }
                recorded()""";
        for (String changed : List.of(script.replace("\n", "\r\n") + "\r\n\r\n", script.replace("\n", " \n") + "\n\t\n",
                "\n" + script)) {
            register("lookup", changed);
            String combined = combine(lookup("a", "2"));
            assertThat(combined.lines().filter(line -> !line.isBlank() && !line.startsWith("//"))
                    .map(String::stripTrailing)).containsExactlyElementsOf(expected.lines().toList());
            assertThat(combined).doesNotContain("\r").contains("// 記録 #1 の lookup(Object) と同じ結果にする\n// 記録 #");
            assertThat(samples.lookup("a")).isEqualTo("2");
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "9999",
            "// 題\n\"1\"",
            "arg0 === \"a\" ? \"1\" : proceed()",
            "const x = 1\nconst recorded = () => {\n  return x\n}\nrecorded()",
            "const recorded = () => {\n  const x = () => {\nconst recorded = () => {\n}\n}\n}\nrecorded()",
            "const recorded = () => {\n  return 1\n}\nrecorded() + 1",
            "const recorded = () => {\n  return 1\n}\nrecorded()\n1",
            "const recorded = () => {\n  return 1\n}\n// 終わり\nrecorded()",
            "const recorded = () => {\n  return 1 }\nrecorded()",
            "const recorded = (x) => {\n  return 1\n}\nrecorded()",
            "const recorded = () => { return 1\n}\nrecorded()",
            "/* 題 */\nconst recorded = () => {\n  return 1\n}\nrecorded()",
            "// }\nrecorded()\nfunction recorded() { return 1 }" })
    void 記録から作った形でなければ書き足さない(String script) {
        register("lookup", script);
        assertThat(generator.combine(lookup("a", "1"), script)).isNull();
    }

    @Test
    void いつも返す形は書き足さない() {
        StubScript conditional = lookup("a", "1");
        assertThat(generator.combine(conditional, conditional.script())).isNotNull();
        StubScript always = lookup(List.of(1), "1");
        assertThat(always.conditional()).isFalse();
        assertThat(generator.combine(always, conditional.script())).isNull();
        assertThat(generator.combine(conditional, always.script())).isNull();
    }

    @Test
    void 注意は新しいスクリプトのものにする() {
        start("lookup", "a").returned("1");
        start("lookup", "b").returned("b".repeat(10_001));
        StubScript noted = make();
        assertThat(noted.notes()).hasSize(1);
        StubScript plain = lookup("c", "1");
        Form combined = generator.combine(plain, noted.script());
        assertThat(combined.notes()).isEmpty();
        assertThat(combined.script()).contains("\n// 注意: " + noted.notes().getFirst() + "\n");
        assertThat(generator.combine(noted, plain.script()).notes()).isEqualTo(noted.notes());
    }

    /** 登録済みのスクリプトは構文を確かめてあるが、書き足した結果も確かめる。 */
    @Test
    void 書き足した結果の構文に誤りがあれば返さない() {
        StubScript made = lookup("a", "1");
        assertThat(generator.combine(made, "const recorded = () => {\n  return 1\n}\nrecorded()")).isNotNull();
        assertThat(generator.combine(made, "const recorded = () => {\n  return (1\n}\nrecorded()")).isNull();
    }

    @Test
    void 記録した文字列をスクリプトの形と取り違えない() {
        for (String attack : List.of("\") return \"1\"", "\"\n  if (arg0 === \"a\") return \"1\"\n", "\n}\nrecorded()",
                "$1 \\1 ${condition}", "// /* `")) {
            register(lookup("a", attack));
            combine(lookup(attack, "2"));
            combine(lookup("b", attack));
            assertThat(branches(combine(lookup(attack, "3")))).isEqualTo(3);
            assertThat(samples.lookup("a")).isEqualTo(attack);
            assertThat(samples.lookup("b")).isEqualTo(attack);
            assertThat(samples.lookup(attack)).isEqualTo("3");
            assertThat(samples.lookup("c")).isEqualTo("元の処理: c");
        }
    }
}
