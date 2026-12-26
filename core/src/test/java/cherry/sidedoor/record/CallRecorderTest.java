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
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.stream.IntStream;

import org.junit.jupiter.api.Test;

import cherry.sidedoor.record.CallRecorder.Binding;
import cherry.sidedoor.value.SecretMask;
import cherry.sidedoor.value.ThrownException;
import cherry.sidedoor.value.ValueCapture;
import cherry.sidedoor.value.ValueSnapshot;

/** 記録の保持。 */
class CallRecorderTest {

    private static final CallTarget OUTER = new CallTarget("a.Outer", "outer()");

    private static final CallTarget INNER = new CallTarget("a.Inner", "inner(int)");

    /** id が1から始まるもの。 */
    private final CallRecorder recorder = new CallRecorder(SecretMask.NONE, Instant.EPOCH);

    private static void call(RequestRecording recording, CallTarget target, Object... arguments) {
        CallRecording call = recording.start(target, "a.Own.tx", false, false, null, arguments);
        if (call != null) {
            call.returned("result");
        }
    }

    private RequestRecording finished(String request) {
        RequestRecording recording = recorder.start(request);
        call(recording, OUTER);
        recorder.finish(recording, 200);
        return recording;
    }

    @Test
    void 既定では記録しない() {
        assertThat(recorder.isEnabled()).isFalse();
        assertThat(recorder.current()).isNull();
        assertThat(recorder.records()).isEmpty();
    }

    @Test
    void 新しい順に100件だけを残す() {
        for (int i = 1; i <= 101; i++) {
            finished("GET /" + i);
        }
        List<RequestRecord> records = recorder.records();
        assertThat(records).hasSize(100);
        assertThat(records.getFirst().request()).isEqualTo("GET /101");
        assertThat(records.getLast().request()).isEqualTo("GET /2");
        assertThat(records).extracting(RequestRecord::id).isSortedAccordingTo((a, b) -> Long.compare(b, a));
        assertThat(recorder.find(1)).isNull();
        assertThat(recorder.find(101)).isSameAs(records.getFirst());
    }

    /** 前の記録の id で操作しても、起動し直した後の別の記録を指さない。 */
    @Test
    void 起動し直しても番号は1に戻るがidは重ならず後の記録ほど大きい() {
        Instant started = Instant.parse("2026-12-26T00:00:00Z");
        long previous = 0;
        for (CallRecorder each : List.of(new CallRecorder(SecretMask.NONE, started),
                new CallRecorder(SecretMask.NONE, started.plusSeconds(1)), new CallRecorder())) {
            RequestRecording recording = each.start("GET /");
            call(recording, OUTER);
            each.finish(recording, 200);
            RequestRecord record = each.records().getFirst();
            assertThat(record.number()).isEqualTo(1);
            assertThat(record.id()).isGreaterThan(previous);
            assertThat(each.find(previous)).isNull();
            assertThat(each.isPushedOut(previous)).isFalse();
            // JavaScript で正確に扱える範囲。
            assertThat(record.id()).isLessThan(1L << 53);
            previous = record.id();
        }
    }

    @Test
    void 番号でもいま動いているアプリの記録を指定できる() {
        CallRecorder each = new CallRecorder(SecretMask.NONE, Instant.parse("2026-12-26T00:00:00Z"));
        assertThat(each.find(1)).isNull();
        for (int i = 1; i <= 101; i++) {
            RequestRecording recording = each.start("GET /" + i);
            call(recording, OUTER);
            each.finish(recording, 200);
        }
        RequestRecord newest = each.records().getFirst();
        assertThat(each.find(101)).isSameAs(newest);
        assertThat(each.find(newest.id())).isSameAs(newest);
        assertThat(List.of(0L, 1L, 2L, 101L, 102L, -1L)).filteredOn(each::isPushedOut).containsExactly(1L);
        assertThat(List.of(0L, 1L, 102L, 99_999L, -1L)).allMatch(id -> each.find(id) == null);
        each.clear();
        assertThat(each.find(101)).isNull();
        assertThat(each.isPushedOut(1)).isFalse();
    }

    @Test
    void 押し出されて消えた記録を消した記録やまだない記録と区別する() {
        assertThat(recorder.isPushedOut(1)).isFalse();
        for (int i = 1; i <= 102; i++) {
            finished("GET /" + i);
        }
        assertThat(List.of(0L, 1L, 2L, 3L, 102L, 103L)).filteredOn(recorder::isPushedOut).containsExactly(1L, 2L);

        recorder.clear();
        assertThat(List.of(1L, 2L, 3L, 102L, 103L)).noneMatch(recorder::isPushedOut);

        for (int i = 103; i <= 203; i++) {
            finished("GET /" + i);
        }
        assertThat(List.of(1L, 102L, 103L, 104L, 203L, 204L)).filteredOn(recorder::isPushedOut).containsExactly(103L);
    }

    @Test
    void 呼出しが1つもなければ残さず番号も使わない() {
        recorder.finish(recorder.start("GET /none"), 200);
        assertThat(recorder.records()).isEmpty();
        finished("GET /1");
        assertThat(recorder.records()).extracting(RequestRecord::id).containsExactly(1L);
    }

    @Test
    void 呼出しは1000件まで残し途中から記録しなかったことを示す() {
        RequestRecording recording = recorder.start("GET /");
        CallRecording outer = recording.start(OUTER, "a.Own.tx", false, false, null, new Object[0]);
        for (int i = 1; i <= 999; i++) {
            call(recording, INNER, i);
        }
        assertThat(recording.toRecord(1, 200).truncated()).isFalse();
        call(recording, INNER, 1000);
        outer.returned("last");
        recorder.finish(recording, 200);

        RequestRecord record = recorder.records().getFirst();
        assertThat(record.truncated()).isTrue();
        assertThat(record.calls()).hasSize(1000);
        assertThat(record.calls().getLast().arguments()).containsExactly("999");
        // 上限に達する前に始まった外側の呼出しの結果は残る。
        assertThat(record.calls().getFirst().result().text()).isEqualTo("\"last\"");
        assertThat(record.calls().getFirst().finishOrder()).isEqualTo(999);
    }

    @Test
    void 長い例外のメッセージとリクエストは切る() {
        RequestRecording recording = recorder.start("GET /" + "a".repeat(2000));
        recording.start(OUTER, "a.Own.tx", false, false, null, new Object[0])
                .threw(new IllegalStateException("m".repeat(2000)));
        recorder.finish(recording, 200);
        RequestRecord record = recorder.records().getFirst();
        assertThat(record.request()).hasSize(1001).endsWith("a…");
        assertThat(record.calls().getFirst().exception().message()).hasSize(1001).endsWith("m…");
    }

    /** エラー画面への転送や、非同期の処理の再開では、同じリクエストの処理が続く。 */
    @Test
    void 終わった後に処理が続いたリクエストの記録は置き換える() {
        RequestRecording recording = finished("GET /1");
        finished("GET /2");
        call(recording, INNER, 1);
        recorder.finish(recording, 404);

        assertThat(recorder.records()).extracting(RequestRecord::request).containsExactly("GET /2", "GET /1");
        RequestRecord record = recorder.records().getLast();
        assertThat(record.status()).isEqualTo(404);
        assertThat(record.calls()).extracting(CallRecord::target).containsExactly(OUTER, INNER);
        assertThat(record.calls()).extracting(CallRecord::index).containsExactly(0, 1);
    }

    @Test
    void 消した後に処理が続いてもよみがえらない() {
        RequestRecording recording = finished("GET /1");
        assertThat(recorder.clear()).isEqualTo(1);
        recorder.finish(recording, 404);
        assertThat(recorder.records()).isEmpty();
        assertThat(recorder.clear()).isZero();
    }

    @Test
    void 例外が届いたときのステータスは後で変わっても500とする() {
        RequestRecording recording = recorder.start("GET /");
        call(recording, OUTER);
        recording.fail(new IllegalStateException("first"));
        recorder.finish(recording, 200);
        recording.fail(new IllegalStateException("second"));
        recorder.finish(recording, 401);
        RequestRecord record = recorder.records().getFirst();
        assertThat(record.status()).isEqualTo(500);
        assertThat(record.exception()).isEqualTo(new ThrownException("java.lang.IllegalStateException", "first"));
    }

    @Test
    void 値の写しが増えすぎると古い記録から写しだけを消す() {
        CallRecorder recorder = new CallRecorder();
        List<Integer> numbers = IntStream.range(0, 999).boxed().toList();
        for (int i = 0; i < 26; i++) {
            RequestRecording recording = recorder.start("GET /" + i);
            for (int j = 0; j < 20; j++) {
                CallRecording call = recording.start(new CallTarget("a.B", "c(int)"), "a.B.c", false, false,
                        null, new Object[0]);
                assertThat(call).isNotNull();
                call.returned(numbers);
            }
            recorder.finish(recording, 200);
        }
        List<RequestRecord> records = recorder.records();
        assertThat(records).hasSize(26);
        assertThat(records.getLast().calls()).allSatisfy(call -> {
            assertThat(call.snapshot()).isInstanceOf(ValueSnapshot.Omitted.class);
            assertThat(call.result()).isEqualTo(new ValueCapture(SecretMask.NONE).result("", "", numbers).summary());
        });
        assertThat(records.get(24).calls())
                .allSatisfy(call -> assertThat(call.snapshot()).isInstanceOf(ValueSnapshot.Items.class));
    }

    @Test
    void 写しを消してもスタブの印は残る() {
        RequestRecording recording = recorder.start("GET /");
        for (boolean stubbed : List.of(false, true, true)) {
            CallRecording call = recording.start(INNER, "a.Own.tx", false, stubbed, null, new Object[] { 1 });
            if (recording.toRecord(1, 200).calls().size() == 1) {
                call.passedThrough();
            }
            call.returned("result");
        }
        RequestRecord record = recording.toRecord(1, 200);
        for (RequestRecord each : List.of(record, record.withoutSnapshots())) {
            assertThat(each.calls()).extracting(CallRecord::stubbed).containsExactly(false, true, true);
            assertThat(each.calls()).extracting(CallRecord::replaced).containsExactly(false, false, true);
        }
    }

    record Item(String code, int quantity) {
    }

    /** 戻り値だけなら、ちょうど上限に収まる。 */
    @Test
    void 引数の写しもすべての記録の上限に含めて数え写しを消すときはともに消す() {
        List<Integer> numbers = IntStream.range(0, 999).boxed().toList();
        for (int i = 0; i < 25; i++) {
            RequestRecording recording = recorder.start("GET /" + i);
            for (int j = 0; j < 20; j++) {
                CallRecording call = recording.start(new CallTarget("a.B", "c(a.Item)"), "a.B.c", false, false,
                        null, new Object[] { new Item("A" + j, j) });
                assertThat(call).isNotNull();
                call.returned(numbers);
            }
            recorder.finish(recording, 200);
        }
        assertThat(recorder.records().getLast().calls()).allSatisfy(
                call -> assertThat(call.argumentValues()).singleElement().isInstanceOf(ValueSnapshot.Omitted.class));
        assertThat(recorder.records().get(23).calls()).allSatisfy(
                call -> assertThat(call.argumentValues()).singleElement().isInstanceOf(ValueSnapshot.Fields.class));
    }

    @Test
    void リクエストを処理しているスレッドでだけ記録の対象になる() throws Exception {
        RequestRecording recording = recorder.start("GET /");
        try (Binding _ = recorder.bind(recording); ExecutorService executor = Executors.newSingleThreadExecutor()) {
            assertThat(recorder.current()).isSameAs(recording);
            assertThat(executor.submit(recorder::current).get()).isNull();
            RequestRecording nested = recorder.start("GET /nested");
            try (Binding _ = recorder.bind(nested)) {
                assertThat(recorder.current()).isSameAs(nested);
            }
            assertThat(recorder.current()).isSameAs(recording);
        }
        assertThat(recorder.current()).isNull();
    }

    @Test
    void 並行するリクエストの呼出しが混ざらない() throws Exception {
        try (ExecutorService executor = Executors.newFixedThreadPool(8)) {
            List<Future<?>> futures = new ArrayList<>();
            for (int i = 0; i < 90; i++) {
                int n = i;
                futures.add(executor.submit(() -> {
                    RequestRecording recording = recorder.start("GET /" + n);
                    try (Binding _ = recorder.bind(recording)) {
                        for (int j = 0; j < 50; j++) {
                            call(recorder.current(), INNER, n);
                        }
                    }
                    recorder.finish(recording, 200);
                }));
            }
            for (Future<?> future : futures) {
                future.get();
            }
        }
        assertThat(recorder.records()).hasSize(90).allSatisfy(record -> assertThat(record.calls()).hasSize(50)
                .allSatisfy(call -> assertThat("GET /" + call.arguments().getFirst()).isEqualTo(record.request())));
        assertThat(recorder.records()).extracting(RequestRecord::id).doesNotHaveDuplicates();
    }
}
