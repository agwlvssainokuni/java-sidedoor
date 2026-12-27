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
import cherry.sidedoor.record.RequestRecord;
import cherry.sidedoor.record.RequestRecording;
import cherry.sidedoor.record.TestCalls;
import cherry.sidedoor.resolve.ClassResolver;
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

        String accept(Object form, @Nullable Object origin) {
            return form + "" + origin;
        }

        String placeAll(String orderNo, String customerId, String productCode, int quantity) {
            return orderNo + customerId + productCode + quantity;
        }

        int decrease(String productCode, int quantity) {
            return productCode.length() - quantity;
        }

        String send(String text) {
            return text;
        }
    }

    record Origin(String password, String traceId, String ip) {
    }

    record OrderForm(String orderNo, String customerId, int quantity) {
    }

    record Nested(OrderForm header) {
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
        return TestCalls.start(recording, method, arguments);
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
                counterpart == null ? null : new Counterpart(counterpart, counterpart.calls().get(1)),
                (_, name) -> registered.get(name));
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
        // 引数にリクエストを見分ける値がないことは、重ねて知らせない。
        assertThat(forms(request("placeAll", new Object[] { "A-1", "C1", "P1", 1 }, "decrease", "P1", 1),
                request("placeAll", new Object[] { "B-2", "C1", "P1", 2 }, "decrease", "P1", 2)).getFirst().warnings())
                .singleElement().asString().startsWith(WIDENED);
    }

    /** コントローラから呼んだ処理の中で、指定した呼出しを行ったリクエスト。 */
    private static RequestRecord request(String outer, Object[] content, String name, Object... arguments) {
        CallRecorder recorder = new CallRecorder();
        RequestRecording recording = recorder.start("POST /orders");
        CallRecording place = start(recording, outer, content);
        start(recording, name, arguments).returned(1);
        place.returned("x");
        recorder.finish(recording, 200);
        return recorder.records().getFirst();
    }

    private List<String> warnings(String outer, Object[] content, String name, Object... arguments) {
        Form form = forms(request(outer, content, name, arguments), null).getFirst();
        assertThat(form.form()).isEqualTo(Kind.CONDITIONAL);
        return form.warnings();
    }

    private static final String SHARED = "が見当たらないので、引数の同じ呼出しなら、ほかのリクエストにもこの結果を返します";

    /** 在庫を減らす処理のように、注文番号を受け取らないと、同じ商品の別の注文にも効く。 */
    @Test
    void リクエストを見分ける値が引数になければほかのリクエストにも効くことを知らせる() {
        Object[] order = { "A-1", "C1", "P1", 1 };
        assertThat(warnings("placeAll", order, "decrease", "P1", 1))
                .containsExactly("引数に orderNo(A-1)、customerId(C1)" + SHARED);
        assertThat(warnings("placeAll", order, "decrease", "X", 1))
                .containsExactly("引数に orderNo(A-1)、customerId(C1)など" + SHARED);
        // 顧客や商品だけがないときは、注文番号で見分けられる。
        assertThat(warnings("placeAll", order, "find", "A-1", "x")).isEmpty();
        assertThat(warnings("placeAll", order, "send", "注文 A-1 を受け付けました")).isEmpty();
        // 引数にあるのに条件にできないことは、notes で示す。
        assertThat(warnings("placeAll", order, "accept", new OrderForm("A-1", "C1", 1), "x")).isEmpty();
        // いつも返す形には、別の注意がある。
        assertThat(forms(request("placeAll", order, "decrease", "P1", 1), null).getLast().warnings()).singleElement()
                .asString().startsWith(ALWAYS);
    }

    @Test
    void 隠した値と毎回変わる値はリクエストを見分ける値に数えず長い値は途中までを示す() {
        String traceId = "6b1f0a3c9d2e4f58a7b6c5d4e3f2a1b0";
        assertThat(warnings("accept", new Object[] { new Origin("open-sesame", traceId, "あ\n" + "い".repeat(40)), 1 },
                "decrease", "P1", 1)).containsExactly("引数に ip(あ " + "い".repeat(28) + "…)" + SHARED);
        assertThat(warnings("accept", new Object[] { new OrderForm("", "C1", 1), "x" }, "decrease", "P1", 1))
                .containsExactly("引数に customerId(C1)、origin(x)" + SHARED);
    }

    /** 数量のような数は、違うリクエストでもよく同じになるので、見分ける値とはみなさない。 */
    @Test
    void リクエストの内容の文字列が分からなければ知らせない() {
        assertThat(warnings("decrease", new Object[] { "", 7 }, "find", "P1", "x")).isEmpty();
        assertThat(warnings("accept", new Object[] { new Nested(new OrderForm("A-1", "C1", 1)), 7 }, "find", "P1", "x"))
                .isEmpty();
        // 最初の処理自身の引数は、すべてリクエストの内容になる。
        RequestRecord record = request("decrease", new Object[] { "P1", 1 }, "find", "P1", "x");
        assertThat(generator.propose(record, record.calls().getFirst(), null, (_, _) -> null).forms().getFirst().warnings())
                .isEmpty();
    }
}
