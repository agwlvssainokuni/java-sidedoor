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

import java.io.InputStream;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.IntStream;
import java.util.stream.Stream;

import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;

import cherry.sidedoor.record.RequestInputs.Distance;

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

    /** @param at 日時(秒)。現在時刻を使うと、続けて呼んだときに同じ値になることがある */
    private static RequestInputs invite(String email, String traceId, long at) {
        return inputs(INVITE, 1L, new Origin("127.0.0.1", traceId),
                new Command(new Email(email), "ja", Instant.ofEpochSecond(at)));
    }

    @Test
    void 値を1つずつ残し毎回変わりそうな値を分ける() {
        RequestInputs base = invite("a@example.com", "6b1f0a3c9d2e4f58a7b6c5d4e3f2a1b0", 1);
        RequestInputs same = invite("a@example.com", "7b1f0a3c9d2e4f58a7b6c5d4e3f2a1b0", 2);
        RequestInputs other = invite("b@example.com", "8b1f0a3c9d2e4f58a7b6c5d4e3f2a1b0", 3);
        // 1、ip、email、language と、traceId、at。
        assertThat(base.values()).hasSize(4);
        assertThat(base.changing()).hasSize(2);
        assertThat(same.values()).isEqualTo(base.values());
        assertThat(same.distanceFrom(base)).isEqualTo(new Distance(0, 2));
        assertThat(other.distanceFrom(base)).isEqualTo(new Distance(1, 2));
        assertThat(base.distanceFrom(base)).isEqualTo(new Distance(0, 0));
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
        RequestInputs base = inputs(FIND, Stream.of(1), new Bulk("a", Collections.unmodifiableList(List.of(1))));
        assertThat(base.values()).hasSize(1);
        assertThat(base.changing()).hasSize(2);
        RequestInputs other = inputs(FIND, InputStream.nullInputStream(),
                new Bulk("a", Collections.unmodifiableList(List.of(1))));
        assertThat(other.changing()).hasSize(2).isNotEqualTo(base.changing());
    }

    record Header(String orderNo, @Nullable String coupon) {
    }

    record Product(String code, int quantity) {
    }

    record Order(@Nullable Header header, List<Product> products, Map<String, Object> options) {
    }

    private static RequestInputs order(@Nullable Header header, Map<String, Object> options, Product... products) {
        return inputs(INVITE, new Order(header, List.of(products), options));
    }

    /** 要求の本文を、業務の処理へそのまま渡すとき。 */
    @Test
    void 内側のオブジェクトと並びの中も場所ごとに見分ける() {
        Header header = new Header("A-1", null);
        Map<String, Object> gift = Map.of("gift", true);
        Product pen = new Product("P1", 1);
        Product ink = new Product("P2", 1);
        RequestInputs base = order(header, gift, pen, ink);
        assertThat(order(header, gift, pen, ink).distanceFrom(base)).isEqualTo(new Distance(0, 0));
        for (RequestInputs other : List.of(order(new Header("A-2", null), gift, pen, ink),
                order(new Header("A-1", "SALE"), gift, pen, ink), order(null, gift, pen, ink),
                order(header, Map.of("gift", false), pen, ink), order(header, Map.of(), pen, ink),
                order(header, gift, pen, new Product("P3", 1)), order(header, gift, pen), order(header, gift))) {
            assertThat(other.distanceFrom(base).values()).isPositive();
            assertThat(base.distanceFrom(other).values()).isPositive();
        }
        // 違うところの多いものほど、遠い。
        assertThat(order(header, gift, pen, new Product("P3", 2)).distanceFrom(base))
                .isGreaterThan(order(header, gift, pen, new Product("P3", 1)).distanceFrom(base));
    }

    @Test
    void 内側の値も毎回変わりそうなものを分け順のない集合は順を見ない() {
        Function<Integer, RequestInputs> traced = i -> inputs(INVITE, Map.of("at", List.of(Instant.ofEpochSecond(i)),
                "origin", List.of(new Origin("127.0.0.1", "6b1f0a3c9d2e4f58a7b6c5d4e3f2a1b" + i))));
        assertThat(traced.apply(1).distanceFrom(traced.apply(2))).isEqualTo(new Distance(0, 2));
        assertThat(inputs(INVITE, new LinkedHashSet<>(List.of("a", "b")))
                .distanceFrom(inputs(INVITE, new LinkedHashSet<>(List.of("b", "a"))))).isEqualTo(new Distance(0, 0));
        assertThat(inputs(INVITE, Set.of("a", "b")).distanceFrom(inputs(INVITE, Set.of("a", "c"))).values())
                .isPositive();
    }

    /** 残す値の数の上限より後ろだけが違っても、違うことは分かる。 */
    @Test
    void 長い並びの後ろのほうの違いも分かる() {
        List<Integer> numbers = IntStream.range(0, 900).boxed().toList();
        List<Integer> changed = new ArrayList<>(numbers);
        changed.set(899, 0);
        RequestInputs base = inputs(INVITE, numbers);
        assertThat(base.values()).hasSize(200);
        assertThat(inputs(INVITE, changed).distanceFrom(base).values()).isPositive();
    }

    /** 値は、呼び出した時点のもの。大きすぎて内側をたどれなければ、直に持つ値だけで見分ける。 */
    @Test
    void 内側をたどれなくても直に持つ値で見分ける() {
        // 並びだけが大きすぎるときと、合わせると大きすぎるとき。
        for (int count : new int[] { 5_000, 999 }) {
            List<Integer> huge = IntStream.range(0, count).boxed().toList();
            assertThat(inputs(INVITE, new Bulk("a", huge)).values()).hasSize(1);
            assertThat(inputs(INVITE, new Bulk("a", huge)).distanceFrom(inputs(INVITE, new Bulk("b", huge))).values())
                    .isOne();
        }
        List<Integer> items = new ArrayList<>(List.of(1));
        CallRecording call = start(INVITE, new Bulk("a", items));
        items.add(2);
        call.returned(1);
        assertThat(record().inputs()).isEqualTo(inputs(INVITE, new Bulk("a", List.of(1))));
    }

    /** 一覧で勧める組と、内容の違うリクエストどうしの注意に使う。 */
    @Test
    void 入れ子の値が同じ成功を基準に選ぶ() {
        CallRecorder recorder = new CallRecorder();
        Product pen = new Product("P1", 1);
        for (String orderNo : List.of("A-1", "A-2", "A-1")) {
            RequestRecording each = recorder.start("POST /orders");
            CallRecording call = each.start(INVITE, "", false, false, null,
                    new Object[] { new Order(new Header(orderNo, null), List.of(pen), Map.of()) });
            assertThat(call).isNotNull();
            call.returned(1);
            recorder.finish(each, recorder.records().size() == 2 ? 409 : 200);
        }
        List<RequestRecord> records = recorder.records();
        RecordPairs pairs = new RecordPairs(records);
        assertThat(pairs.baseFor(records.getFirst())).isEqualTo(records.getLast());
        assertThat(records.getFirst().differsInArguments(records.getLast())).isFalse();
        assertThat(records.getFirst().differsInArguments(records.get(1))).isTrue();
    }

    /** 失敗したリクエストは途中で終わり、エラー応答の処理のように、失敗したときだけ動くものもある。 */
    @Test
    void 片方にしかない場所の値は違いに数えない() {
        RequestInputs shorter = inputs(FIND, "a");
        call(FIND, "a");
        call(INVITE, "b");
        RequestInputs longer = record().inputs();
        assertThat(shorter.distanceFrom(longer)).isEqualTo(new Distance(0, 0));
        assertThat(longer.distanceFrom(shorter)).isEqualTo(new Distance(0, 0));
    }

    @Test
    void 同じ場所が1つもなければ別の処理なのですべて違うとする() {
        assertThat(inputs(FIND, "a", "b").distanceFrom(inputs(INVITE, "a", "b"))).isEqualTo(new Distance(2, 0));
        assertThat(inputs(FIND).distanceFrom(inputs(INVITE))).isEqualTo(new Distance(0, 0));
    }

    @Test
    void 同じ値でも場所が違えば区別する() {
        assertThat(inputs(FIND, "a", "b").distanceFrom(inputs(FIND, "b", "a"))).isEqualTo(new Distance(2, 0));
        call(FIND, "a");
        call(FIND, "a");
        assertThat(record().inputs().values()).hasSize(2);
    }

    @Test
    void 毎回変わりそうな値の違いよりほかの値の違いを先に見る() {
        assertThat(new Distance(0, 5)).isLessThan(new Distance(1, 0)).isGreaterThan(new Distance(0, 4));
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
    void 残す値の数には上限がある() {
        IntStream.range(0, 300).forEach(i -> call(FIND, i));
        assertThat(record().inputs().values()).hasSize(200);
    }

    @Test
    void 呼出しがなければ何も残さない() {
        assertThat(record().inputs()).isEqualTo(new RequestInputs(Map.of(), Map.of()));
    }
}
