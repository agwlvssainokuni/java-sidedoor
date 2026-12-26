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
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.Mockito.mock;

import java.lang.reflect.Method;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.springframework.context.ApplicationContext;

import cherry.sidedoor.generate.ProposedStub.Form;
import cherry.sidedoor.generate.ProposedStub.Kind;
import cherry.sidedoor.generate.StubScriptGenerator.Counterpart;
import cherry.sidedoor.record.CallRecorder;
import cherry.sidedoor.record.CallRecording;
import cherry.sidedoor.record.CallTarget;
import cherry.sidedoor.record.RequestRecord;
import cherry.sidedoor.record.RequestRecording;
import cherry.sidedoor.resolve.ClassResolver;
import cherry.sidedoor.resolve.MethodNotation;
import cherry.sidedoor.script.ScriptEvaluator;
import cherry.sidedoor.script.ValueConverter;

/** 選べる形を勧める順と、形ごとの注意。 */
class ProposedStubTest {

    static class Samples {

        String find(String key, String traceId) {
            return key + traceId;
        }

        String now() {
            return "now";
        }

        void place(String orderNo) {
            throw new IllegalStateException(orderNo);
        }
    }

    private static final String ALWAYS = "引数によらず、いつも";

    private static final String WIDENED = "引数の違うリクエストと比べた";

    private final ScriptEvaluator scriptEvaluator = new ScriptEvaluator(mock(ApplicationContext.class),
            getClass().getClassLoader());

    private final StubScriptGenerator generator = new StubScriptGenerator(new ClassResolver(getClass().getClassLoader()),
            scriptEvaluator, new ValueConverter(getClass().getClassLoader()));

    private static CallRecording start(RequestRecording recording, String name, Object... arguments) {
        Method method = Stream.of(Samples.class.getDeclaredMethods()).filter(each -> each.getName().equals(name))
                .findFirst().orElseThrow();
        CallRecording call = recording.start(new CallTarget(Samples.class.getName(), MethodNotation.canonical(method)), "",
                method.getReturnType() == void.class, false, null, arguments);
        assertThat(call).isNotNull();
        return call;
    }

    /** コントローラから呼んだ place(orderNo) の中で、指定した呼出しを行ったリクエスト。 */
    private static RequestRecord order(String orderNo, String name, Object... arguments) {
        CallRecorder recorder = new CallRecorder();
        RequestRecording recording = recorder.start("POST /orders");
        CallRecording place = start(recording, "place", orderNo);
        start(recording, name, arguments).returned("x");
        place.returned(null);
        recorder.finish(recording, 200);
        return recorder.records().getFirst();
    }

    private ProposedStub propose(RequestRecord record, @Nullable RequestRecord counterpart, Map<String, String> registered) {
        ProposedStub proposed = generator.propose(record, record.calls().get(1),
                counterpart == null ? null : new Counterpart(counterpart, counterpart.calls().get(1)), registered::get);
        assertThat(proposed.className()).isEqualTo(Samples.class.getName());
        return proposed;
    }

    private List<Form> forms(RequestRecord record, @Nullable RequestRecord counterpart) {
        return propose(record, counterpart, Map.of()).forms();
    }

    @Test
    void 条件つきいつも返す形の順に並べる() {
        List<Form> forms = forms(order("A-1", "find", "A-1", "t1"), null);
        assertThat(forms).extracting(Form::form, Form::name).containsExactly(tuple(Kind.CONDITIONAL, "A-1,t1"),
                tuple(Kind.UNCONDITIONAL, null));
        assertThat(forms.getFirst().warnings()).isEmpty();
        assertThat(forms.getFirst().script()).contains("if (arg0 === \"A-1\"");
        assertThat(forms.getLast().warnings()).singleElement().asString().startsWith(ALWAYS);
        assertThat(forms.getLast().script()).endsWith("\n\"x\"");
    }

    @Test
    void 引数のないメソッドではいつも返すことを注意しない() {
        assertThat(forms(order("A-1", "now"), null)).singleElement()
                .isEqualTo(new Form(Kind.UNCONDITIONAL, null, "// 記録 #1 の now() と同じ結果にする\n\"x\"", List.of(),
                        List.of()));
    }

    @Test
    void 同じ名前のスタブが登録済みで中身が違えば置き換わることを知らせる() {
        RequestRecord record = order("A-1", "find", "A-1", "t1");
        List<Form> others = propose(record, null, Map.of("B-2,t1", "1", "a", "2")).forms();
        assertThat(others).extracting(Form::warnings).satisfies(warnings -> assertThat(warnings.toString())
                .doesNotContain("置き換わります"));
        List<Form> same = propose(record, null, Map.of("A-1,t1", "1", "", "2")).forms();
        assertThat(same.getFirst().warnings()).containsExactly("登録すると、いまの同じ名前のスタブと置き換わります");
        assertThat(same.getLast().warnings()).hasSize(2).last().isEqualTo("登録すると、いまの名前のないスタブと置き換わります");
        // ファイルから登録したものには、終わりに改行が付く。
        assertThat(propose(record, null, Map.of("A-1,t1", same.getFirst().script() + "\n")).forms().getFirst().warnings())
                .isEmpty();
    }

    /** 内容の違うリクエストと比べると、見分けに要る引数まで、値が違うので条件から外れる。 */
    @Test
    void 見分けに要る引数が外れたときだけそのことを知らせる() {
        RequestRecord record = order("A-1", "find", "A-1", "t");
        List<Form> other = forms(record, order("B-2", "find", "B-2", "t"));
        assertThat(other).extracting(Form::form, Form::name).containsExactly(tuple(Kind.CONDITIONAL, "t"),
                tuple(Kind.UNCONDITIONAL, null));
        assertThat(other.getFirst().warnings()).singleElement().asString().startsWith(WIDENED);
        assertThat(other.getLast().warnings()).noneMatch(warning -> warning.startsWith(WIDENED));
        // 同じ内容のリクエストなら、毎回変わる引数が外れただけ。
        assertThat(forms(record, order("A-1", "find", "A-1", "t2")).getFirst().warnings()).isEmpty();
        // 内容が違っても、この呼出しの引数が同じなら、何も外れない。
        assertThat(forms(record, order("B-2", "find", "A-1", "t")).getFirst().warnings()).isEmpty();
    }
}
