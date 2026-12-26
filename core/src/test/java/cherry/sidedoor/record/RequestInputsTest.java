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
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.stream.IntStream;

import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;

/** リクエストの内容を見分けるための目印と、リクエストを代表する呼出し。 */
class RequestInputsTest {

    private static final CallTarget INVITE = new CallTarget("a.InvitationService", "invite()");

    private static final CallTarget RESOLVER = new CallTarget("a.ContextResolver", "resolve()");

    private static final CallTarget FIND = new CallTarget("a.Repository", "find()");

    record Email(String value) {
    }

    /** 接続元と、リクエストごとに変わる追跡用の ID。 */
    record Origin(String ip, String traceId) {
    }

    record Command(@Nullable Email email, String language, Instant at) {
    }

    record Bulk(String name, List<Integer> items) {
    }

    private final RequestRecording recording = new CallRecorder().start("POST /");

    private CallRecording start(CallTarget target, @Nullable Object... arguments) {
        CallRecording call = recording.start(target, "", false, false, null, arguments);
        assertThat(call).isNotNull();
        return call;
    }

    private void call(CallTarget target, @Nullable Object... arguments) {
        start(target, arguments).returned(1);
    }

    private RequestRecord record() {
        return recording.toRecord(1, 200);
    }

    private static RequestInputs inputs(CallTarget target, @Nullable Object... arguments) {
        RequestInputsTest test = new RequestInputsTest();
        test.call(target, arguments);
        return test.record().inputs();
    }

    private static RequestInputs invite(String email, String traceId) {
        return inputs(INVITE, 1L, new Origin("127.0.0.1", traceId), new Command(new Email(email), "ja", Instant.now()));
    }

    /** target にあって base にない値の数。 */
    private static int missing(List<String> target, List<String> base) {
        Set<String> marks = new HashSet<>(target);
        marks.removeAll(base);
        return marks.size();
    }

    @Test
    void 値ごとに目印を付け毎回変わりそうな値を分ける() {
        RequestInputs base = invite("a@example.com", "6b1f0a3c9d2e4f58a7b6c5d4e3f2a1b0");
        RequestInputs same = invite("a@example.com", "7b1f0a3c9d2e4f58a7b6c5d4e3f2a1b0");
        RequestInputs other = invite("b@example.com", "8b1f0a3c9d2e4f58a7b6c5d4e3f2a1b0");
        // 1、ip、email、language と、traceId、at。
        assertThat(base.values()).hasSize(4).allMatch(mark -> mark.matches("[0-9a-f]{1,8}:[0-9a-f]{1,8}"));
        assertThat(base.changing()).hasSize(2);
        assertThat(same.values()).isEqualTo(base.values());
        assertThat(missing(same.changing(), base.changing())).isEqualTo(2);
        assertThat(missing(other.values(), base.values())).isEqualTo(1);
    }

    /** 引数にそのまま渡した UUID などは、対象を指すことが多い。日時は、処理を始めた時刻であることが多い。 */
    @Test
    void 引数そのものは日時だけを毎回変わりそうな値とする() {
        assertThat(inputs(FIND, new UUID(1, 2), "6b1f0a3c9d2e4f58a7b6c5d4e3f2a1b0", null, new byte[16]))
                .satisfies(inputs -> {
                    assertThat(inputs.values()).hasSize(4);
                    assertThat(inputs.changing()).isEmpty();
                });
        assertThat(inputs(FIND, Instant.EPOCH).values()).isEmpty();
        assertThat(inputs(FIND, Instant.EPOCH).changing()).hasSize(1);
    }

    @Test
    void 中身の一部しか分からない値は同点のときだけ使う() {
        RequestInputs base = inputs(FIND, List.of(1, 2), new Bulk("a", List.of(1)));
        assertThat(base.values()).hasSize(1);
        assertThat(base.changing()).hasSize(2);
        assertThat(inputs(FIND, List.of(1, 3), new Bulk("a", List.of(1))).changing()).hasSize(2)
                .isNotEqualTo(base.changing());
    }

    /** 失敗したときだけ動く処理の引数と、値の違いを区別するため。 */
    @Test
    void 場所が同じかどうかも分かる() {
        String base = inputs(FIND, "a").values().getFirst();
        String other = inputs(FIND, "b").values().getFirst();
        assertThat(other).isNotEqualTo(base);
        assertThat(other.split(":", 2)[0]).isEqualTo(base.split(":", 2)[0]);
        assertThat(inputs(INVITE, "a").values().getFirst().split(":", 2)[0]).isNotEqualTo(base.split(":", 2)[0]);
    }

    @Test
    void 同じ値でも場所が違えば違う目印にする() {
        assertThat(inputs(FIND, "a", "b").values()).doesNotContainAnyElementsOf(inputs(FIND, "b", "a").values());
        assertThat(inputs(FIND, "a").values()).doesNotContainAnyElementsOf(inputs(INVITE, "a").values());
        call(FIND, "a");
        call(FIND, "a");
        assertThat(record().inputs().values()).doesNotHaveDuplicates().hasSize(2);
    }

    /** フィルタなどの呼出しと、業務の処理の中の呼出しは、手がかりにしない。 */
    @Test
    void コントローラから直に呼んだ処理だけを見る() {
        call(FIND, "認証");
        recording.enterHandler();
        CallRecording invite = start(INVITE, "a");
        call(FIND, "中");
        invite.returned(1);
        call(FIND, "次");
        RequestRecord record = record();
        assertThat(record.outermostCalls()).extracting(call -> call.arguments().getFirst()).containsExactly("\"a\"", "\"次\"");
        assertThat(record.inputs().values()).hasSize(2);
        assertThat(record.withoutSnapshots().inputs()).isEqualTo(record.inputs());
    }

    @Test
    void 補助の処理が先に動いても中の呼出しが多い処理を代表にする() {
        call(RESOLVER);
        CallRecording origin = start(RESOLVER, "request");
        call(FIND);
        origin.returned(1);
        CallRecording invite = start(INVITE, "a");
        call(FIND, 1);
        call(FIND, 2);
        invite.returned(1);
        call(RESOLVER, "後の処理");
        assertThat(record().mainCall().target()).isEqualTo(INVITE);
    }

    @Test
    void 中の呼出しの数が同じなら引数のあるもの先のものを代表にする() {
        call(RESOLVER);
        assertThat(record().mainCall().target()).isEqualTo(RESOLVER);
        call(INVITE, "a");
        call(FIND, "b");
        assertThat(record().mainCall().target()).isEqualTo(INVITE);
    }

    @Test
    void 目印の数には上限がある() {
        IntStream.range(0, 300).forEach(i -> call(FIND, i));
        assertThat(record().inputs().values()).hasSize(200);
    }

    @Test
    void 呼出しがなければ目印もない() {
        assertThat(record().inputs()).isEqualTo(new RequestInputs(List.of(), List.of()));
    }
}
