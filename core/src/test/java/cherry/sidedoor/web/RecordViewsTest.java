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
import java.util.List;

import org.junit.jupiter.api.Test;

import cherry.sidedoor.record.CallRecord;
import cherry.sidedoor.record.CallTarget;
import cherry.sidedoor.record.RequestRecord;
import cherry.sidedoor.web.RecordViews.CallView;
import cherry.sidedoor.web.RecordViews.ComparisonView;
import cherry.sidedoor.web.RecordViews.RecordView;
import cherry.sidedoor.web.RecordViews.RecordsView;

/** 記録の応答のうち、core のテストのクラスパスにないトランザクションの部品が要る項目。ほかは {@link RecordingApiTest} で確かめる。 */
class RecordViewsTest {

    private static final String SUMMARY = "\"id\":1,\"startedAt\":\"2026-01-02T03:04:05.678+09:00\","
            + "\"request\":\"POST /\",\"status\":200,\"callCount\":2,\"stubbed\":true,\"replaced\":false,";

    private static final String FIRST_CALL = "\"firstCall\":{\"className\":\"a.B\",\"method\":\"c0()\",\"arguments\":[]},"
            + "\"inputs\":{\"values\":[],\"changing\":[]}";

    private final ApiJson json = new ApiJson(getClass().getClassLoader());

    /** 外側の呼出しでは、スタブが動いている。 */
    private static CallRecord call(int index, boolean rolledBack) {
        return new CallRecord(index, index, 1 - index, new CallTarget("a.B", "c" + index + "()"), List.of(), List.of(),
                null, null, null, "a.B.c0", index == 0, false, index == 0, index == 0, false, rolledBack);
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
    void トランザクションが中で始まった呼出しと取消しの場所にtransactionInsideを付ける() {
        CallRecord call = new CallRecord(0, 0, 0, new CallTarget("a.B", "c()"), List.of(), List.of(), null, null, null,
                null, false, true, true, false, false, false);
        assertThat(json.format(CallView.of(call))).isEqualTo("{\"index\":0,\"depth\":0,\"className\":\"a.B\","
                + "\"method\":\"c()\",\"arguments\":[],\"outcome\":\"RETURNED\",\"transactionInside\":true}");
        RequestRecord record = new RequestRecord(1, OffsetDateTime.parse("2026-01-02T03:04:05.678+09:00"), "POST /", 200,
                null, false, List.of(call), 0, 0);
        assertThat(json.format(ComparisonView.of(record, record))).endsWith(
                "\"rollbackPoints\":[{\"className\":\"a.B\",\"method\":\"c()\",\"transactionInside\":true}]}");
    }

    @Test
    void 取消しになったかどうかは比較の違いにならない() {
        assertThat(json.format(ComparisonView.of(record(true, true), record(false, false)))).isEqualTo(
                "{\"base\":1,\"target\":1,\"differences\":[],\"rollbackPoints\":[{\"className\":\"a.B\",\"method\":\"c0()\"}]}");
    }
}
