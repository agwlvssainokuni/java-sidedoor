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

package cherry.sidedoor.web;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Objects;
import java.util.function.Supplier;
import java.util.stream.IntStream;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;

import cherry.sidedoor.generate.RollbackScript;
import cherry.sidedoor.record.CallRecord;
import cherry.sidedoor.record.CallRecorder;
import cherry.sidedoor.record.CallRecording;
import cherry.sidedoor.record.CallTarget;
import cherry.sidedoor.record.RequestInputs;
import cherry.sidedoor.record.RequestRecord;
import cherry.sidedoor.record.RequestRecording;
import cherry.sidedoor.web.RecordViews.CallView;
import cherry.sidedoor.web.RecordViews.ComparisonView;
import cherry.sidedoor.web.RecordViews.RecordView;
import cherry.sidedoor.web.RecordViews.RecordsView;

/** 記録の応答のうち、core のテストのクラスパスにないトランザクションの部品が要る項目。ほかは {@link RecordingApiTest} で確かめる。 */
class RecordViewsTest {

    private static final String OUTSIDE = "決済やメールの送信のような、データベースの外への作用は取り消せないので、別に差し替えてください";

    private static final String SUMMARY = "\"id\":1,\"startedAt\":\"2026-01-02T03:04:05.678+09:00\","
            + "\"request\":\"POST /\",\"status\":200,\"callCount\":2,\"stubbed\":true,\"replaced\":false,";

    private static final String FIRST_CALL = "\"firstCall\":{\"className\":\"a.B\",\"method\":\"c0()\",\"arguments\":[]}";

    private final ApiJson json = new ApiJson(getClass().getClassLoader());

    /** 外側の呼出しでは、スタブが動いている。 */
    private static CallRecord call(int index, boolean rolledBack) {
        return new CallRecord(index, index, 1 - index, new CallTarget("a.B", "c" + index + "()"), List.of(), List.of(),
                RequestInputs.NONE, List.of(), null, null, null, "a.B.c0", index == 0, false, index == 0, index == 0,
                false, rolledBack);
    }

    private static RequestRecord record(boolean... rolledBack) {
        return new RequestRecord(1, OffsetDateTime.parse("2026-01-02T03:04:05.678+09:00"), "POST /", 200, null, false,
                List.of(call(0, rolledBack[0]), call(1, rolledBack[1])), 0, 0);
    }

    private static String calls(String outer, String inner) {
        return "\"calls\":[{\"index\":0,\"depth\":0,\"className\":\"a.B\",\"method\":\"c0()\",\"arguments\":[],"
                + "\"outcome\":\"RETURNED\",\"transaction\":\"a.B.c0\",\"stubbed\":true,\"replaced\":false" + outer + "},"
                + "{\"index\":1,\"depth\":1,\"className\":\"a.B\",\"method\":\"c1()\",\"arguments\":[],"
                + "\"outcome\":\"RETURNED\",\"transaction\":\"a.B.c0\"" + inner + "}]";
    }

    @Test
    void 取消しになった呼出しがあれば一覧と1件と呼出しにrolledBackを付ける() {
        RequestRecord outer = record(true, false);
        assertThat(json.format(RecordsView.of(List.of(outer))))
                .isEqualTo("{\"records\":[{" + SUMMARY + "\"rolledBack\":true," + FIRST_CALL + "}]}");
        assertThat(json.format(RecordView.detail(outer))).isEqualTo("{" + SUMMARY + "\"rolledBack\":true," + FIRST_CALL
                + "," + calls(",\"rolledBack\":true", "") + "}");
        // スタブが動いていない、内側の呼出しだけに付くこともある。
        assertThat(json.format(RecordView.detail(record(false, true)))).isEqualTo("{" + SUMMARY + "\"rolledBack\":true,"
                + FIRST_CALL + "," + calls("", ",\"rolledBack\":true") + "}");
    }

    @Test
    void 取消しになった呼出しがなければrolledBackを省く() {
        RequestRecord record = record(false, false);
        assertThat(json.format(RecordsView.of(List.of(record))))
                .isEqualTo("{\"records\":[{" + SUMMARY + FIRST_CALL + "}]}");
        assertThat(json.format(RecordView.detail(record)))
                .isEqualTo("{" + SUMMARY + FIRST_CALL + "," + calls("", "") + "}");
    }

    @Test
    void トランザクションが中で始まった呼出しに印を付け取消しの場所に注意を付ける() {
        CallRecord call = new CallRecord(0, 0, 0, new CallTarget("a.B", "c()"), List.of(), List.of(),
                RequestInputs.NONE, List.of(), null, null, null,
                null, false, true, true, false, false, false);
        assertThat(json.format(CallView.of(call))).isEqualTo("{\"index\":0,\"depth\":0,\"className\":\"a.B\","
                + "\"method\":\"c()\",\"arguments\":[],\"outcome\":\"RETURNED\",\"transactionInside\":true}");
        RequestRecord record = new RequestRecord(1, OffsetDateTime.parse("2026-01-02T03:04:05.678+09:00"), "POST /", 200,
                null, false, List.of(call), 0, 0);
        assertThat(json.format(ComparisonView.of(record, record))).endsWith("\"rollbackPoints\":[{\"className\":\"a.B\","
                + "\"method\":\"c()\",\"script\":" + json.format(RollbackScript.of(true).script())
                + ",\"warnings\":[\"メソッドの中で始まるトランザクションを、外側の1つにまとめて取り消します\","
                + "\"確定をきっかけに動く処理(監査の記録など)は動きません\",\"" + OUTSIDE + "\"]}]}");
    }

    /** 要約は同じでも、12件目からが違う並びを返す。 */
    private static RequestRecord returning(int differing) {
        CallRecorder recorder = new CallRecorder();
        RequestRecording recording = recorder.start("POST /");
        List<Integer> value = IntStream.range(0, 30).mapToObj(i -> i < 30 - differing ? 7 : 8).toList();
        Objects.requireNonNull(recording.start(new CallTarget("a.B", "c()"), "", false, false, null, new Object[0]))
                .returned(value);
        recorder.finish(recording, 200);
        return recorder.records().getFirst();
    }

    @Test
    void 違う場所は10件までとし残りの数を添える() {
        String two = json.format(ComparisonView.of(returning(0), returning(2)));
        assertThat(two).contains("\"places\":[{\"path\":\"[28]\",\"base\":\"7\",\"target\":\"8\"},"
                + "{\"path\":\"[29]\",\"base\":\"7\",\"target\":\"8\"}]}]").doesNotContain("morePlaces");
        assertThat(json.format(ComparisonView.of(returning(0), returning(10)))).contains("\"path\":\"[29]\"")
                .doesNotContain("morePlaces");
        assertThat(json.format(ComparisonView.of(returning(0), returning(12))))
                .contains("\"path\":\"[27]\"", "}],\"morePlaces\":2}").doesNotContain("\"path\":\"[28]\"");
        assertThat(json.format(ComparisonView.of(returning(0), returning(0)))).contains("\"differences\":[]");
    }

    @Test
    void 片方だけの呼出しには最初のものと数を付ける() {
        RequestRecord empty = new RequestRecord(1, OffsetDateTime.parse("2026-01-02T03:04:05.678+09:00"), "POST /", 200,
                null, false, List.of(), 0, 0);
        String base = json.format(ComparisonView.of(record(false, false), empty));
        assertThat(base).contains("{\"kind\":\"CALL\",\"base\":{\"index\":1,", ",\"baseOnly\":2}]")
                .doesNotContain("targetOnly");
        assertThat(json.format(ComparisonView.of(empty, record(false, false))))
                .contains("{\"kind\":\"CALL\",\"target\":{\"index\":1,", ",\"targetOnly\":2}]").doesNotContain("baseOnly");
    }

    @Test
    void 取消しになったかどうかは比較の違いにならない() {
        assertThat(json.format(ComparisonView.of(record(true, true), record(false, false)))).isEqualTo(
                "{\"base\":1,\"target\":1,\"differences\":[],\"rollbackPoints\":[{\"className\":\"a.B\",\"method\":\"c0()\",\"script\":"
                        + json.format(RollbackScript.of(false).script()) + ",\"warnings\":[\"" + OUTSIDE + "\"]}]}");
    }

    /** 指定した値を順に返したリクエスト。 */
    private static RequestRecord returning(int status, Object... values) {
        CallRecorder recorder = new CallRecorder();
        RequestRecording recording = recorder.start("POST /");
        for (int i = 0; i < values.length; i++) {
            CallRecording call = recording.start(new CallTarget("a.B", "c" + i + "()"), "", false, false, null,
                    new Object[0]);
            if (call != null) {
                call.returned(values[i]);
            }
        }
        recorder.finish(recording, status);
        return recorder.records().getFirst();
    }

    /** 見られなかったことを、違いがないことと区別する。 */
    @Test
    void 中身を比べられなかった呼出しを示し記録の外で失敗したとは言わない() {
        Supplier<Object[]> values = () -> new Object[] { Stream.of(1), "a",
                new Cart("A-1", Collections.unmodifiableList(new ArrayList<>(List.of(1)))) };
        String compared = json.format(ComparisonView.of(returning(200, values.get()), returning(500, values.get())));
        assertThat(compared).contains("\"differences\":[],\"uncompared\":["
                + "{\"index\":0,\"className\":\"a.B\",\"method\":\"c0()\",\"reason\":\"Head\"},"
                + "{\"index\":2,\"className\":\"a.B\",\"method\":\"c2()\","
                + "\"reason\":\"lines: UnmodifiableRandomAccessList\"}],"
                + "\"rollbackPoints\"").doesNotContain("outsideCalls", "truncated");

        // 比べられたものと、違いとして挙げたものは示さない。
        assertThat(json.format(ComparisonView.of(returning(200, "a"), returning(500, "a"))))
                .contains("\"outsideCalls\":true").doesNotContain("uncompared");
        assertThat(json.format(ComparisonView.of(returning(200, Stream.of(1)), returning(500, "a"))))
                .contains("\"kind\":\"VALUE\"").doesNotContain("uncompared");
    }

    private record Cart(String no, List<Integer> lines) {
    }

    @Test
    void 比べられなかった呼出しは10件まで示す() {
        Object[] values = Stream.generate(() -> Stream.of(1)).limit(12).toArray();
        assertThat(json.format(ComparisonView.of(returning(200, values), returning(200, values))))
                .contains("\"method\":\"c9()\"").doesNotContain("\"method\":\"c10()\"");
    }

    @Test
    void 途中から記録していなければtruncatedを付け記録の外で失敗したとは言わない() {
        RequestRecord cut = returning(200, Stream.generate(() -> 1).limit(1_001).toArray());
        assertThat(cut.truncated()).isTrue();
        RequestRecord whole = returning(500, Stream.generate(() -> 1).limit(1_000).toArray());
        for (ComparisonView each : List.of(ComparisonView.of(cut, whole), ComparisonView.of(whole, cut))) {
            assertThat(json.format(each)).contains("\"truncated\":true").doesNotContain("outsideCalls");
        }
        assertThat(json.format(ComparisonView.of(returning(200, 1), whole))).doesNotContain("truncated");
    }
}
