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

import java.io.InputStream;
import java.lang.reflect.Method;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.springframework.context.ApplicationContext;

import cherry.sidedoor.generate.ReplayPlan.Stub;
import cherry.sidedoor.record.CallRecording;
import cherry.sidedoor.record.CallTarget;
import cherry.sidedoor.record.CallRecorder;
import cherry.sidedoor.record.RequestRecord;
import cherry.sidedoor.record.RequestRecording;
import cherry.sidedoor.resolve.ClassResolver;
import cherry.sidedoor.resolve.MethodNotation;
import cherry.sidedoor.script.ScriptEvaluator;
import cherry.sidedoor.script.ValueConverter;

/** 成功した記録を何度でも成功させる、スタブの組。 */
class ReplayPlannerTest {

    interface Samples {

        String find(String key);

        String charge(String orderNo);

        long next();

        String rate();

        InputStream open(String key);
    }

    /** 記録に加える呼出し。引数がなければ null。 */
    private record Call(String name, @Nullable String argument, Object result) {
    }

    private final ReplayPlanner planner = new ReplayPlanner(new StubScriptGenerator(
            new ClassResolver(getClass().getClassLoader()),
            new ScriptEvaluator(mock(ApplicationContext.class), getClass().getClassLoader()),
            new ValueConverter(getClass().getClassLoader())));

    private static Call call(String name, @Nullable String argument, Object result) {
        return new Call(name, argument, result);
    }

    private static RequestRecord record(int status, Call... calls) {
        CallRecorder recorder = new CallRecorder();
        RequestRecording recording = recorder.start("POST /orders");
        for (Call each : calls) {
            Method method = Stream.of(Samples.class.getDeclaredMethods())
                    .filter(one -> one.getName().equals(each.name())).findFirst().orElseThrow();
            CallRecording call = recording.start(
                    new CallTarget(Samples.class.getName(), MethodNotation.canonical(method)), "", false, false, null,
                    each.argument() == null ? new Object[0] : new Object[] { each.argument() });
            assertThat(call).isNotNull();
            if (each.result() instanceof Exception e) {
                call.threw(e);
            } else {
                call.returned(each.result());
            }
        }
        recorder.finish(recording, status);
        return recorder.records().getFirst();
    }

    private ReplayPlan plan(RequestRecord base, @Nullable RequestRecord target, Map<String, String> registered) {
        return planner.plan(base, target, (callTarget, name) -> registered.get(callTarget.method() + "@" + name));
    }

    private static List<String> describe(ReplayPlan plan) {
        return plan.stubs().stream().map(stub -> "%d %s@%s %s %s%s".formatted(stub.call(), stub.method(), stub.name(),
                stub.form(), stub.difference(), stub.recommended() ? " 勧める" : "")).toList();
    }

    @Test
    void 結果が違ったものと行わなかったものを勧め同じだったものは勧めない() {
        ReplayPlan plan = plan(record(201, call("find", "C1", "bob"), call("charge", "A-1", "PAY-1")),
                record(409, call("find", "C1", "bob"), call("charge", "A-1", new IllegalStateException("済み"))), Map.of());
        assertThat(describe(plan)).containsExactly("0 find(java.lang.String)@C1 CONDITIONAL null",
                "1 charge(java.lang.String)@A-1 CONDITIONAL EXCEPTION 勧める");
        assertThat(plan.stubs().getLast().script()).contains("if (arg0 === \"A-1\") return \"PAY-1\"");
        assertThat(plan.unavailable()).isEmpty();
    }

    /** 採番のように、引数で見分けられないものは、ほかのリクエストにも同じ値を返してしまう。 */
    @Test
    void いつも返す形は失敗の原因とみてよいときだけ勧める() {
        RequestRecord base = record(201, call("next", null, 5L), call("rate", null, "1.5"), call("charge", "A-1", "PAY-1"));
        assertThat(describe(plan(base, record(500, call("next", null, 6L), call("rate", null, new IllegalStateException())),
                Map.of()))).containsExactly("0 next()@null UNCONDITIONAL VALUE",
                        "1 rate()@null UNCONDITIONAL EXCEPTION 勧める",
                        "2 charge(java.lang.String)@A-1 CONDITIONAL CALL 勧める");
        assertThat(describe(plan(base, null, Map.of()))).containsExactly("0 next()@null UNCONDITIONAL null",
                "1 rate()@null UNCONDITIONAL null", "2 charge(java.lang.String)@A-1 CONDITIONAL null 勧める");
    }

    @Test
    void 同じメソッドの呼出しは1つにまとめどれかが要るなら勧める() {
        ReplayPlan plan = plan(record(200, call("find", "C1", "bob"), call("find", "C2", "carol")),
                record(409, call("find", "C1", "bob"), call("find", "C2", "dave")), Map.of());
        assertThat(plan.stubs()).singleElement().satisfies(stub -> {
            assertThat(stub.recommended()).isTrue();
            assertThat(stub.script()).contains("return \"bob\"", "return \"carol\"");
        });
    }

    @Test
    void 作れないものは理由とともに分け残りは作る() {
        RequestRecord base = record(200, call("open", "f", InputStream.nullInputStream()), call("find", "C1", "bob"));
        ReplayPlan plan = plan(base, record(409, call("find", "C1", new IllegalStateException())), Map.of());
        assertThat(plan.stubs()).extracting(Stub::call).containsExactly(1);
        assertThat(plan.unavailable()).singleElement().satisfies(each -> {
            assertThat(each.call()).isZero();
            assertThat(each.method()).isEqualTo("open(java.lang.String)");
            assertThat(each.reason()).contains("スクリプトを作れません");
        });
        // 比べた結果に違いがなければ、失敗の原因ではないので知らせない。比べていなければ、すべて知らせる。
        assertThat(plan(base, record(409, call("open", "f", InputStream.nullInputStream()),
                call("find", "C1", new IllegalStateException())), Map.of()).unavailable()).isEmpty();
        assertThat(plan(base, null, Map.of()).unavailable()).hasSize(1);
    }

    @Test
    void 登録済みのスタブを置き換えるなら知らせる() {
        RequestRecord base = record(200, call("find", "C1", "bob"));
        assertThat(plan(base, null, Map.of("find(java.lang.String)@C1", "1")).stubs().getFirst().warnings())
                .contains("登録すると、いまの同じ名前のスタブと置き換わります");
        assertThat(plan(base, null, Map.of("find(java.lang.String)@C2", "1")).stubs().getFirst().warnings().toString())
                .doesNotContain("置き換わります");
    }
}
