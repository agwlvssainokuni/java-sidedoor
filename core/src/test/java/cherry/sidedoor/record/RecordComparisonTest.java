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

import java.io.IOException;
import java.util.List;
import java.util.Optional;
import java.util.stream.Stream;

import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import cherry.sidedoor.record.RecordComparison.Difference;
import cherry.sidedoor.record.RecordComparison.Kind;
import cherry.sidedoor.record.RecordComparison.RollbackPoint;

/** 2つの記録の比較。 */
class RecordComparisonTest {

    private static final CallTarget REGISTER = new CallTarget("a.Service", "register(java.lang.String)");

    private static final CallTarget FIND = new CallTarget("a.Repository", "find(java.lang.String)");

    private static final CallTarget SAVE = new CallTarget("a.Repository", "save(java.lang.Object)");

    private static final CallTarget NOTIFY = new CallTarget("a.Mailer", "send()");

    private record Dto(int id, String name) {
    }

    /** 記録に加える呼出し。 */
    private interface Call {

        void addTo(RequestRecording recording);
    }

    private static Call returning(CallTarget target, @Nullable Object value, Call... inner) {
        return recording -> {
            CallRecording call = start(recording, target, false);
            Stream.of(inner).forEach(each -> each.addTo(recording));
            call.returned(value);
        };
    }

    private static Call throwing(CallTarget target, Throwable e, Call... inner) {
        return recording -> {
            CallRecording call = start(recording, target, false);
            Stream.of(inner).forEach(each -> each.addTo(recording));
            call.threw(e);
        };
    }

    private static CallRecording start(RequestRecording recording, CallTarget target, boolean returnsVoid) {
        CallRecording call = recording.start(target, "a.Own.tx", returnsVoid, false, new Object[0]);
        assertThat(call).isNotNull();
        return call;
    }

    private static RequestRecord record(int status, Call... calls) {
        RequestRecording recording = new RequestRecording("POST /");
        Stream.of(calls).forEach(each -> each.addTo(recording));
        return recording.toRecord(1, status);
    }

    private static String describe(Difference difference) {
        return difference.kind() + " " + describe(difference.base()) + " / " + describe(difference.target());
    }

    private static String describe(@Nullable CallRecord call) {
        return call == null ? "-" : call.index() + ":" + call.target().method() + "="
                + (call.exception() != null ? call.exception().type()
                        : call.result() == null ? "void" : call.result().text());
    }

    /** 1回目は登録し、2回目は登録済みなので例外にする、よくある処理。 */
    @Test
    void 終わった順に突き合わせ内側の最初の違いを候補にする() {
        RequestRecord base = record(200, returning(REGISTER, new Dto(1, "bob"),
                returning(FIND, Optional.empty()), returning(SAVE, new Dto(1, "bob"))));
        RequestRecord target = record(500, throwing(REGISTER, new IllegalStateException("重複"),
                returning(FIND, Optional.of(new Dto(1, "bob")))));
        RecordComparison comparison = RecordComparison.of(base, target);
        // 呼び出した順なら、最も外側の register の違いが先になる。
        assertThat(comparison.differences()).extracting(RecordComparisonTest::describe).containsExactly(
                "PRESENCE 1:find(java.lang.String)=Optional.empty"
                        + " / 1:find(java.lang.String)=Optional[Dto{id=1, name=\"bob\"}]",
                "CALL 2:save(java.lang.Object)=Dto{id=1, name=\"bob\"}"
                        + " / 0:register(java.lang.String)=java.lang.IllegalStateException");
        assertThat(comparison.suggested()).isZero();
        assertThat(comparison.outsideCalls()).isFalse();
    }

    static Stream<Arguments> 呼出しの組() {
        Dto dto = new Dto(1, "a");
        return Stream.of(
                pair("同じ値", returning(FIND, 1), returning(FIND, 1), null),
                pair("1回目だけ例外", throwing(FIND, new IOException("a")), returning(FIND, 1), Kind.EXCEPTION),
                pair("2回目だけ例外", returning(FIND, 1), throwing(FIND, new IOException("a")), Kind.EXCEPTION),
                pair("例外の型", throwing(FIND, new IOException("a")), throwing(FIND, new IllegalStateException("a")),
                        Kind.EXCEPTION),
                pair("例外のメッセージ", throwing(FIND, new IOException("a")), throwing(FIND, new IOException("b")), null),
                pair("null かどうか", returning(FIND, null), returning(FIND, dto), Kind.PRESENCE),
                pair("空のリストかどうか", returning(FIND, List.of()), returning(FIND, List.of(1)), Kind.PRESENCE),
                pair("0 かどうか", returning(FIND, 1), returning(FIND, 0), Kind.PRESENCE),
                pair("false かどうか", returning(FIND, true), returning(FIND, false), Kind.PRESENCE),
                pair("どちらも値がないとき", returning(FIND, null), returning(FIND, Optional.empty()), Kind.VALUE),
                pair("値の内容", returning(FIND, dto), returning(FIND, new Dto(2, "a")), Kind.VALUE),
                pair("メソッド", returning(FIND, dto), returning(SAVE, dto), Kind.CALL));
    }

    private static Arguments pair(String name, Call base, Call target, @Nullable Kind expected) {
        return Arguments.argumentSet(name, base, target, expected);
    }

    @ParameterizedTest
    @MethodSource("呼出しの組")
    void 違いを種類に分ける(Call base, Call target, @Nullable Kind expected) {
        RecordComparison comparison = RecordComparison.of(record(200, base), record(200, target));
        assertThat(comparison.differences()).extracting(Difference::kind)
                .containsExactlyElementsOf(expected == null ? List.of() : List.of(expected));
        assertThat(comparison.suggested()).isEqualTo(expected == null ? null : 0);
    }

    @Test
    void 戻り値のないメソッドは例外の有無だけを比べる() {
        Call nothing = recording -> start(recording, NOTIFY, true).returned(null);
        assertThat(RecordComparison.of(record(200, nothing), record(200, nothing)).differences()).isEmpty();
        assertThat(RecordComparison.of(record(200, nothing), record(200, throwing(NOTIFY, new IOException())))
                .differences()).extracting(Difference::kind).containsExactly(Kind.EXCEPTION);
    }

    @Test
    void 呼び出したメソッドが違えばそこから後は比べない() {
        RecordComparison comparison = RecordComparison.of(
                record(200, returning(FIND, 1), returning(SAVE, 1), returning(FIND, 1)),
                record(200, returning(FIND, 1), returning(NOTIFY, 1), returning(FIND, 0)));
        assertThat(comparison.differences()).extracting(RecordComparisonTest::describe)
                .containsExactly("CALL 1:save(java.lang.Object)=1 / 1:send()=1");
    }

    @Test
    void 片方の呼出しが先に終わればその側を省く() {
        RequestRecord longer = record(200, returning(FIND, 1), returning(SAVE, 1), returning(NOTIFY, 1));
        RequestRecord shorter = record(200, returning(FIND, 1));
        assertThat(RecordComparison.of(longer, shorter).differences()).extracting(RecordComparisonTest::describe)
                .containsExactly("CALL 1:save(java.lang.Object)=1 / -");
        assertThat(RecordComparison.of(shorter, longer).differences()).extracting(RecordComparisonTest::describe)
                .containsExactly("CALL - / 1:save(java.lang.Object)=1");
    }

    /** 採番や時刻のように、原因ではない値の違いよりも、例外や値の有無の違いを優先する。 */
    @Test
    void 候補は例外か値の有無の違いを優先し次に値の違いとする() {
        assertThat(RecordComparison.of(
                record(200, returning(SAVE, 1), returning(FIND, 1), returning(FIND, 1)),
                record(500, returning(SAVE, 2), returning(FIND, 0), throwing(FIND, new IOException())))
                .suggested()).isEqualTo(1);
        assertThat(RecordComparison.of(
                record(200, returning(SAVE, 1), throwing(FIND, new IOException()), returning(FIND, 1)),
                record(500, returning(SAVE, 2), returning(FIND, 1), returning(FIND, 0)))
                .suggested()).isEqualTo(1);
        assertThat(RecordComparison.of(
                record(200, returning(SAVE, 1), returning(FIND, 1)),
                record(500, returning(SAVE, 2), returning(NOTIFY, 1)))
                .suggested()).isEqualTo(0);
    }

    @Test
    void ステータスが違うのに値の違いしかなければ記録の外で失敗した可能性がある() {
        RequestRecord base = record(200, returning(SAVE, 1));
        assertThat(RecordComparison.of(base, record(500, returning(SAVE, 1))).outsideCalls()).isTrue();
        assertThat(RecordComparison.of(base, record(500, returning(SAVE, 2))).outsideCalls()).isTrue();
        assertThat(RecordComparison.of(base, record(200, returning(SAVE, 2))).outsideCalls()).isFalse();
        assertThat(RecordComparison.of(base, record(500, returning(SAVE, 0))).outsideCalls()).isFalse();
        assertThat(RecordComparison.of(base, record(500, throwing(SAVE, new IOException()))).outsideCalls())
                .isFalse();
        assertThat(RecordComparison.of(base, record(500, returning(FIND, 1))).outsideCalls()).isFalse();
    }

    /** 値が index で決まり、比べる側では違う呼出し。 */
    private static CallRecord valued(int index, CallTarget target, Object value, boolean replaced) {
        return new CallRecord(index, 0, index, target, List.of(), List.of(), ValueSummary.of(value), null,
                value instanceof Exception e ? ThrownException.of(e) : null, null, false, false, replaced, replaced,
                false);
    }

    private static RequestRecord recordOf(int status, CallRecord... calls) {
        return new RequestRecord(1, record(200).startedAt(), "POST /", status, null, false, List.of(calls), 0, 0);
    }

    @Test
    void 同じ種類の違いではスタブで差し替えた結果より元の処理の結果の違いを候補にする() {
        RequestRecord base = recordOf(200, valued(0, FIND, 1, false), valued(1, SAVE, 1, false),
                valued(2, NOTIFY, 1, false));
        assertThat(RecordComparison.of(base, recordOf(500, valued(0, FIND, 2, true), valued(1, SAVE, 2, false),
                valued(2, NOTIFY, 2, false))).suggested()).isEqualTo(1);
        // 種類の違いは、それより先に見る。
        assertThat(RecordComparison.of(base, recordOf(500, valued(0, FIND, 2, false), valued(1, SAVE, 0, true),
                valued(2, NOTIFY, 2, false))).suggested()).isEqualTo(1);
        assertThat(RecordComparison.of(base, recordOf(500, valued(0, FIND, 2, true), valued(1, SAVE, 2, true)))
                .suggested()).isZero();
        // スタブが例外を投げたのなら、それが原因になる。
        assertThat(RecordComparison.of(base, recordOf(500, valued(0, FIND, new IllegalStateException(), true),
                valued(1, SAVE, 0, false))).suggested()).isZero();
    }

    private static CallRecord call(int index, CallTarget target, boolean startsTransaction) {
        return call(index, target, startsTransaction, false);
    }

    private static CallRecord call(int index, CallTarget target, boolean startsTransaction,
            boolean transactionInside) {
        return new CallRecord(index, 0, index, target, List.of(), List.of(), null, null, null, "tx", startsTransaction,
                transactionInside, false, false, false);
    }

    @Test
    void 基準の記録でトランザクションを始めたメソッドを重複なく返す() {
        RequestRecord template = record(200);
        RequestRecord base = new RequestRecord(1, template.startedAt(), "POST /", 200, null, false,
                List.of(call(0, REGISTER, true), call(1, FIND, false), call(2, NOTIFY, false, true),
                        call(3, REGISTER, false, true), call(4, NOTIFY, false, true), call(5, SAVE, false, true),
                        call(6, SAVE, true)),
                0, 0);
        RequestRecord target = new RequestRecord(2, template.startedAt(), "POST /", 200, null, false,
                List.of(call(0, SAVE, true)), 0, 0);
        assertThat(RecordComparison.of(base, target).rollbackPoints()).containsExactly(new RollbackPoint(REGISTER, false),
                new RollbackPoint(NOTIFY, true), new RollbackPoint(SAVE, false));
    }
}
