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

package cherry.sidedoor.record;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.List;
import java.util.stream.Stream;

import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;

import cherry.sidedoor.value.SecretMask;

/** 成功した記録を繰り返すために、結果を差し替える呼出し。 */
class ReplayCallTest {

    private static final CallTarget AUTH = new CallTarget("a.Users", "load()");

    private static final CallTarget PLACE = new CallTarget("a.Service", "place()");

    private static final CallTarget PAY = new CallTarget("a.Payment", "pay()");

    private static final CallTarget FIND = new CallTarget("a.Repository", "find()");

    private static final CallTarget CHARGE = new CallTarget("a.Gateway", "charge()");

    private static final CallTarget INSERT = new CallTarget("a.Repository", "insert()");

    private static final CallTarget AUDIT = new CallTarget("a.Audit", "write()");

    private static final IllegalStateException FAILED = new IllegalStateException("x");

    private record Call(CallTarget target, @Nullable Object result, List<Call> inner) {

        void addTo(RequestRecording recording) {
            CallRecording call = recording.start(target, "a.Own.tx", false, false, null, new Object[0]);
            assertThat(call).isNotNull();
            inner.forEach(each -> each.addTo(recording));
            if (result instanceof Exception e) {
                call.threw(e);
            } else {
                call.returned(result);
            }
        }
    }

    private static Call call(CallTarget target, @Nullable Object result, Call... inner) {
        return new Call(target, result, List.of(inner));
    }

    private static RequestRecord record(int status, Call... calls) {
        RequestRecording recording = new RequestRecording("POST /", SecretMask.NONE);
        Stream.of(calls).forEach(each -> each.addTo(recording));
        return recording.toRecord(1, status);
    }

    private static List<String> describe(List<ReplayCall> calls) {
        return calls.stream().map(call -> "%s %s %s%s".formatted(call.base().target().method(), call.difference(),
                call.target() == null ? "-" : call.target().target().method(), call.needed() ? " 要" : "")).toList();
    }

    @Test
    void 末端の呼出しのうち結果が違うものと失敗した記録で行わなかったものを差し替える() {
        RequestRecord base = record(201, call(PLACE, "OK", call(FIND, "c"), call(PAY, "P", call(CHARGE, "P")),
                call(INSERT, 1), call(AUDIT, 1)));
        // 失敗した後の処理は、途中で終わっても、後始末の続きがあっても、行わなかったものとする。
        for (Call[] after : new Call[][] { {}, { call(AUDIT, 1) } }) {
            Call[] inner = Stream.concat(Stream.of(call(FIND, "c"), call(PAY, FAILED, call(CHARGE, FAILED))),
                    Stream.of(after)).toArray(Call[]::new);
            assertThat(describe(ReplayCall.of(base, record(409, call(PLACE, FAILED, inner))))).containsExactly(
                    "find() null find()", "charge() EXCEPTION charge() 要", "insert() CALL - 要",
                    after.length == 0 ? "write() CALL - 要" : "write() null write()");
        }
    }

    @Test
    void 毎回変わりそうな値だけの違いなら差し替えなくてよい() {
        RequestRecord base = record(200, call(FIND, Instant.EPOCH), call(CHARGE, 5));
        assertThat(describe(ReplayCall.of(base, record(409, call(FIND, Instant.MAX), call(CHARGE, 6)))))
                .containsExactly("find() VALUE find()", "charge() VALUE charge() 要");
    }

    /** 差し替えると、ほかのリクエストに、記録したときの値を見せ続けることになる。 */
    @Test
    void 値の違いは後ろに原因があれば差し替えなくてよい() {
        RequestRecord base = record(201, call(FIND, "在庫1"), call(CHARGE, 1), call(INSERT, 1));
        assertThat(describe(ReplayCall.of(base, record(409, call(FIND, "在庫0"), call(CHARGE, 0))))).containsExactly(
                "find() VALUE find()", "charge() PRESENCE charge() 要", "insert() CALL - 要");
        // 値の違いで失敗したなら、その後の処理は行われない。
        assertThat(describe(ReplayCall.of(base, record(409, call(FIND, "在庫0"))))).containsExactly(
                "find() VALUE find() 要", "charge() CALL - 要", "insert() CALL - 要");
    }

    @Test
    void 比べる記録がなければ末端の呼出しをすべて差し替える() {
        RequestRecord base = record(201, call(PLACE, "OK", call(FIND, "c"), call(PAY, "P", call(CHARGE, "P"))),
                call(AUDIT, 1));
        assertThat(describe(ReplayCall.of(base, null))).containsExactly("find() null - 要", "charge() null - 要",
                "write() null - 要");
    }

    @Test
    void コントローラに入る前の呼出しは除く() {
        RequestRecording recording = new RequestRecording("POST /", SecretMask.NONE);
        call(AUTH, "u").addTo(recording);
        recording.enterHandler();
        call(FIND, "c").addTo(recording);
        assertThat(describe(ReplayCall.of(recording.toRecord(1, 200), null))).containsExactly("find() null - 要");
        assertThat(ReplayCall.of(record(200), null)).isEmpty();
    }
}
