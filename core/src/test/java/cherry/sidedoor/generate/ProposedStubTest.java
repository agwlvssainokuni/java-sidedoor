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
import static org.mockito.Mockito.mock;

import java.lang.reflect.Method;
import java.util.List;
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

    private static final String REPLACES = "登録すると、いまのスタブと置き換わります";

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

    private List<Form> propose(RequestRecord record, @Nullable RequestRecord counterpart, @Nullable String registered) {
        ProposedStub proposed = generator.propose(record, record.calls().get(1),
                counterpart == null ? null : new Counterpart(counterpart, counterpart.calls().get(1)), registered);
        assertThat(proposed.className()).isEqualTo(Samples.class.getName());
        return proposed.forms();
    }

    @Test
    void 登録済みでなければ条件つきいつも返す形の順に並べる() {
        List<Form> forms = propose(order("A-1", "find", "A-1", "t1"), null, null);
        assertThat(forms).extracting(Form::form).containsExactly(Kind.CONDITIONAL, Kind.UNCONDITIONAL);
        assertThat(forms.getFirst().warnings()).isEmpty();
        assertThat(forms.getFirst().script()).contains("if (arg0 === \"A-1\"");
        assertThat(forms.getLast().warnings()).singleElement().asString().startsWith(ALWAYS);
        assertThat(forms.getLast().script()).endsWith("\n\"x\"");
    }

    @Test
    void 書き足せるならその形を勧め置き換わる形ではそのことを知らせる() {
        String registered = propose(order("A-1", "find", "A-1", "t1"), null, null).getFirst().script();
        List<Form> forms = propose(order("B-2", "find", "B-2", "t2"), null, registered);
        assertThat(forms).extracting(Form::form).containsExactly(Kind.COMBINED, Kind.CONDITIONAL, Kind.UNCONDITIONAL);
        assertThat(forms.getFirst().script()).contains("\"A-1\"", "\"B-2\"");
        assertThat(forms.getFirst().warnings()).isEmpty();
        assertThat(forms.get(1).warnings()).containsExactly(REPLACES);
        assertThat(forms.get(2).warnings()).hasSize(2).last().isEqualTo(REPLACES);
        // 人が書いたものには書き足せない。
        assertThat(propose(order("B-2", "find", "B-2", "t2"), null, "9999")).extracting(Form::form)
                .containsExactly(Kind.CONDITIONAL, Kind.UNCONDITIONAL);
    }

    @Test
    void 引数のないメソッドではいつも返すことを注意しない() {
        assertThat(propose(order("A-1", "now"), null, null)).singleElement()
                .isEqualTo(new Form(Kind.UNCONDITIONAL, "// 記録 #1 の now() と同じ結果にする\n\"x\"", List.of(), List.of()));
    }

    /** 内容の違うリクエストと比べると、見分けに要る引数まで、値が違うので条件から外れる。 */
    @Test
    void 見分けに要る引数が外れたときだけそのことを知らせる() {
        RequestRecord record = order("A-1", "find", "A-1", "t");
        List<Form> other = propose(record, order("B-2", "find", "B-2", "t"), "9999");
        assertThat(other).extracting(Form::form).containsExactly(Kind.CONDITIONAL, Kind.UNCONDITIONAL);
        assertThat(other.getFirst().warnings()).hasSize(2).first().asString().startsWith(WIDENED);
        assertThat(other.getLast().warnings()).noneMatch(warning -> warning.startsWith(WIDENED));
        // 同じ内容のリクエストなら、毎回変わる引数が外れただけ。
        assertThat(propose(record, order("A-1", "find", "A-1", "t2"), null).getFirst().warnings()).isEmpty();
        // 内容が違っても、この呼出しの引数が同じなら、何も外れない。
        assertThat(propose(record, order("B-2", "find", "A-1", "t"), null).getFirst().warnings()).isEmpty();
    }
}
