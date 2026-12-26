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
import static org.assertj.core.api.Assertions.tuple;

import java.io.IOException;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Random;
import java.util.UUID;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.stream.IntStream;
import java.util.stream.Stream;

import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import cherry.sidedoor.record.RecordComparison.Difference;
import cherry.sidedoor.record.RecordComparison.Kind;
import cherry.sidedoor.record.RecordComparison.RollbackPoint;
import cherry.sidedoor.value.SecretMask;
import cherry.sidedoor.value.ThrownException;
import cherry.sidedoor.value.ValueCapture;
import cherry.sidedoor.value.ValueDifferences;
import cherry.sidedoor.value.ValueDifferences.Place;
import cherry.sidedoor.value.ValueSnapshot;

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
        CallRecording call = recording.start(target, "a.Own.tx", returnsVoid, false, null, new Object[0]);
        assertThat(call).isNotNull();
        return call;
    }

    private static RequestRecord record(int status, Call... calls) {
        RequestRecording recording = new RequestRecording("POST /", SecretMask.NONE);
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
                "CALL 2:save(java.lang.Object)=Dto{id=1, name=\"bob\"} / -",
                "EXCEPTION 0:register(java.lang.String)=Dto{id=1, name=\"bob\"}"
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

    private record Order(String no, List<Dto> lines) {
    }

    /** 要約では、項目の中のオブジェクトや並びは、型の名前か件数だけになる。 */
    @Test
    void 要約が同じでも写しが違えば違いとし違う場所を示す() {
        RequestRecord base = record(200, returning(FIND, new Order("A-1", List.of(new Dto(1, "a")))), returning(SAVE, 1));
        RequestRecord target = record(500, returning(FIND, new Order("A-1", List.of(new Dto(1, "b")))), returning(SAVE, 1));
        assertThat(base.calls().getFirst().result()).isEqualTo(target.calls().getFirst().result());
        RecordComparison comparison = RecordComparison.of(base, target);
        assertThat(comparison.differences()).extracting(Difference::kind, Difference::places)
                .containsExactly(tuple(Kind.VALUE, List.of(new Place("lines[0].name", "\"a\"", "\"b\""))));
        assertThat(comparison.suggested()).isZero();
        // 写しを消した古い記録でも、違うことは分かる。
        assertThat(RecordComparison.of(base, target.withoutSnapshots()).differences()).extracting(Difference::kind)
                .containsExactly(Kind.VALUE);
        assertThat(RecordComparison.of(base.withoutSnapshots(), base).differences()).isEmpty();
    }

    @Test
    void 要約を見比べれば分かる戻り値そのものの違いには場所を示さない() {
        assertThat(RecordComparison.of(record(200, returning(FIND, 1), returning(SAVE, new Dto(1, "a"))),
                record(200, returning(FIND, 2), returning(SAVE, new Dto(2, "a")))).differences())
                .extracting(Difference::places).containsExactly(List.of(), List.of(new Place("id", "1", "2")));
        assertThat(RecordComparison.of(record(200, returning(FIND, 1)), record(500, throwing(FIND, new IOException())))
                .differences()).extracting(Difference::places).containsExactly(List.of());
    }

    @Test
    void 戻り値のないメソッドは例外の有無だけを比べる() {
        Call nothing = recording -> start(recording, NOTIFY, true).returned(null);
        assertThat(RecordComparison.of(record(200, nothing), record(200, nothing)).differences()).isEmpty();
        assertThat(RecordComparison.of(record(200, nothing), record(200, throwing(NOTIFY, new IOException())))
                .differences()).extracting(Difference::kind).containsExactly(Kind.EXCEPTION);
    }

    private static final CallTarget LOAD = new CallTarget("a.Settings", "load()");

    private static final CallTarget CHARGE = new CallTarget("a.Gateway", "charge()");

    private static final CallTarget AUDIT = new CallTarget("a.Audit", "write()");

    private static @Nullable CallTarget suggested(RecordComparison comparison) {
        Integer suggested = comparison.suggested();
        if (suggested == null) {
            return null;
        }
        Difference difference = comparison.differences().get(suggested);
        return (difference.target() != null ? difference.target() : difference.base()).target();
    }

    @Test
    void 片方だけの呼出しがあってもその後を比べる() {
        RecordComparison comparison = RecordComparison.of(
                record(200, returning(FIND, 1), returning(SAVE, 1), returning(FIND, 1)),
                record(200, returning(FIND, 1), returning(NOTIFY, 1), returning(FIND, 0)));
        assertThat(comparison.differences()).extracting(RecordComparisonTest::describe).containsExactly(
                "CALL 1:save(java.lang.Object)=1 / 1:send()=1",
                "PRESENCE 2:find(java.lang.String)=1 / 2:find(java.lang.String)=0");
        assertThat(comparison.suggested()).isEqualTo(1);
    }

    /** 初回だけ、設定を読んでキャッシュする。 */
    @Test
    void 初回だけの処理や2回目だけの処理があっても原因の呼出しを候補にする() {
        IllegalStateException duplicate = new IllegalStateException("決済済み");
        RequestRecord base = record(200, returning(REGISTER, "OK", returning(LOAD, "S"), returning(FIND, 1),
                returning(CHARGE, "R1"), returning(SAVE, 1)));
        RequestRecord target = record(409, throwing(REGISTER, duplicate, returning(FIND, 1), throwing(CHARGE, duplicate)));
        RecordComparison first = RecordComparison.of(base, target);
        assertThat(first.differences()).extracting(Difference::kind).containsExactly(Kind.CALL, Kind.EXCEPTION, Kind.CALL,
                Kind.EXCEPTION);
        assertThat(suggested(first)).isEqualTo(CHARGE);

        RequestRecord audited = record(409, throwing(REGISTER, duplicate, returning(AUDIT, 1), returning(FIND, 1),
                throwing(CHARGE, duplicate)));
        assertThat(suggested(RecordComparison.of(base, audited))).isEqualTo(CHARGE);
        // 呼び出した処理の中だけが違っても、その処理が原因になる。
        assertThat(suggested(RecordComparison.of(
                record(200, returning(FIND, 1), returning(CHARGE, "R1", returning(LOAD, "token"))),
                record(409, returning(FIND, 2), throwing(CHARGE, duplicate))))).isEqualTo(CHARGE);
    }

    /** 読み込んだ状態を見て、サービスが例外を投げる。 */
    @Test
    void 内側の違いのために途中で終わった呼出しは内側の違いより後にする() {
        IllegalStateException shipped = new IllegalStateException("出荷済み");
        Call accepted = returning(FIND, new Dto(1, "ACCEPTED"));
        Call changed = returning(FIND, new Dto(1, "SHIPPED"));
        RequestRecord base = record(200, returning(REGISTER, "OK", accepted, returning(SAVE, 1)));
        assertThat(suggested(RecordComparison.of(base, record(409, throwing(REGISTER, shipped, changed))))).isEqualTo(FIND);
        // 失敗したときだけの処理で終わっても、同じ。
        assertThat(suggested(RecordComparison.of(base,
                record(409, throwing(REGISTER, shipped, changed, returning(AUDIT, 1)))))).isEqualTo(FIND);
        assertThat(suggested(RecordComparison.of(record(200, returning(REGISTER, "OK", accepted)),
                record(409, throwing(REGISTER, shipped, changed, returning(AUDIT, 1)))))).isEqualTo(FIND);
        // 毎回変わりそうな値の違いなら、原因とはみなさない。
        assertThat(suggested(RecordComparison.of(
                record(200, returning(REGISTER, "OK", returning(FIND, Instant.EPOCH), returning(SAVE, 1))),
                record(409, throwing(REGISTER, shipped, returning(FIND, Instant.MAX)))))).isEqualTo(REGISTER);
        // 読み込んで確かめるだけで、ほかに何も呼び出さないサービスでも、原因は内側にある。
        assertThat(suggested(RecordComparison.of(record(200, returning(REGISTER, "OK", returning(LOAD, 1), accepted)),
                record(409, throwing(REGISTER, shipped, changed))))).isEqualTo(FIND);
        assertThat(suggested(RecordComparison.of(record(200, returning(REGISTER, "OK", accepted)),
                record(409, throwing(REGISTER, shipped, changed))))).isEqualTo(FIND);
        assertThat(suggested(RecordComparison.of(
                record(200, returning(REGISTER, "OK", returning(FIND, Instant.EPOCH))),
                record(409, throwing(REGISTER, shipped, returning(FIND, Instant.MAX)))))).isEqualTo(REGISTER);
    }

    /** スタブの値は、わざと違えてあることが多い。もう差し替えたものを勧めても、先へ進まない。 */
    @Test
    void 内側の違いがスタブの値だけなら例外を投げた呼出しを候補にする() {
        RequestRecord base = record(200, returning(REGISTER, "OK", returning(FIND, new Dto(1, "a"))));
        assertThat(suggested(RecordComparison.of(base, record(409,
                throwing(REGISTER, new IllegalStateException(), stubbed(FIND, new Dto(9, "a"), true))))))
                .isEqualTo(REGISTER);
        // null や空にしたのなら、それが原因になりうる。
        assertThat(suggested(RecordComparison.of(base, record(409,
                throwing(REGISTER, new IllegalStateException(), stubbed(FIND, null, true)))))).isEqualTo(FIND);
    }

    private static final CallTarget LOGIN = new CallTarget("a.Accounts", "login()");

    /** ここから、コントローラに入る。 */
    private static final Call HANDLER = RequestRecording::enterHandler;

    /** 認証のたびに、ログインの回数が変わる。 */
    @Test
    void コントローラに入る前の違いはほかに違いがないときだけ候補にする() {
        Call first = returning(LOGIN, new Dto(1, "bob"));
        Call second = returning(LOGIN, new Dto(2, "bob"));
        RequestRecord base = record(200, first, HANDLER, returning(REGISTER, "OK", returning(FIND, new Dto(1, "a")),
                returning(SAVE, 1)));
        assertThat(suggested(RecordComparison.of(base, record(200, second, HANDLER,
                returning(REGISTER, "OK", returning(FIND, new Dto(2, "a")), returning(SAVE, 1)))))).isEqualTo(FIND);
        assertThat(suggested(RecordComparison.of(base, record(200, second, HANDLER,
                returning(REGISTER, "OK", returning(FIND, new Dto(1, "a"))))))).isEqualTo(SAVE);
        assertThat(suggested(RecordComparison.of(base, record(500, second, HANDLER, returning(REGISTER, "OK",
                returning(FIND, new Dto(1, "a")), returning(SAVE, 1)))))).isEqualTo(LOGIN);
        // 認証で断られたのなら、コントローラに入っていないので、それが原因になる。
        assertThat(suggested(RecordComparison.of(base, record(401, returning(LOGIN, null))))).isEqualTo(LOGIN);
    }

    /** 認証で読む利用者は、権限を、中身を調べられない集合に持つことが多い。 */
    @Test
    void 認証の呼出しの中身が分からなくても比べられなかった呼出しに数えない() {
        Supplier<Call> user = () -> returning(LOGIN, new Row(1, 1, Collections.unmodifiableList(new ArrayList<>())));
        RecordComparison comparison = RecordComparison.of(record(200, user.get(), HANDLER, returning(FIND, 1)),
                record(500, user.get(), HANDLER, returning(FIND, 1)));
        assertThat(comparison.uncompared()).isEmpty();
        assertThat(comparison.outsideCalls()).isTrue();
        // コントローラに入る前に断られたのなら、手がかりになりうる。
        assertThat(RecordComparison.of(record(200, user.get(), HANDLER, returning(FIND, 1)), record(401, user.get()))
                .uncompared()).singleElement().satisfies(each -> {
                    assertThat(each.call().target()).isEqualTo(LOGIN);
                    assertThat(each.reason()).isEqualTo("others: UnmodifiableRandomAccessList");
                });
    }

    private static Call stubbed(CallTarget target, @Nullable Object value, boolean replaced, Call... inner) {
        return recording -> {
            CallRecording call = recording.start(target, "a.Own.tx", false, true, null, new Object[0]);
            assertThat(call).isNotNull();
            Stream.of(inner).forEach(each -> each.addTo(recording));
            if (!replaced) {
                call.passedThrough();
            }
            call.returned(value);
        };
    }

    /** スタブを当てた後の比較で、消えた内側の呼出しが並ばないようにする。 */
    @Test
    void スタブが結果を差し替えた呼出しの内側がなくても違いにしない() {
        Call[] inner = { returning(FIND, 1), returning(SAVE, 1) };
        RequestRecord base = record(200, returning(LOAD, 1), returning(REGISTER, "OK", inner), returning(NOTIFY, 1));
        RecordComparison replaced = RecordComparison.of(base,
                record(500, returning(LOAD, 1), stubbed(REGISTER, "OK", true), returning(NOTIFY, 1)));
        assertThat(replaced.differences()).isEmpty();
        assertThat(replaced.outsideCalls()).isTrue();
        // 外側にあるものは、これまでどおり違いにする。
        RecordComparison skipped = RecordComparison.of(base,
                record(500, stubbed(REGISTER, "OK", true), returning(NOTIFY, 1)));
        assertThat(skipped.differences()).extracting(RecordComparisonTest::describe)
                .containsExactly("CALL 0:load()=1 / -");
        // スタブが動いても、元の処理へ進んだときは比べる。
        RecordComparison passed = RecordComparison.of(base,
                record(500, returning(LOAD, 1), stubbed(REGISTER, "OK", false, returning(FIND, 1)),
                        returning(NOTIFY, 1)));
        assertThat(passed.differences()).extracting(RecordComparisonTest::describe)
                .containsExactly("CALL 3:save(java.lang.Object)=1 / -");
        assertThat(passed.outsideCalls()).isFalse();
    }

    /** 元の処理が失敗したときに、代わりの値を返すスタブ。 */
    @Test
    void スタブが結果を差し替えた呼出しの内側の違いは後にする() {
        RequestRecord base = record(200, returning(REGISTER, "OK", returning(FIND, 1), returning(SAVE, 1)),
                returning(CHARGE, new Dto(1, "a")));
        assertThat(suggested(RecordComparison.of(base, record(409, stubbed(REGISTER, "OK", true, returning(FIND, 0)),
                returning(CHARGE, new Dto(2, "a")))))).isEqualTo(CHARGE);
        assertThat(suggested(RecordComparison.of(base, record(409, stubbed(REGISTER, "OK", true, returning(FIND, 0)),
                returning(CHARGE, new Dto(1, "a")))))).isEqualTo(FIND);
    }

    private static List<Integer> numbers(int count, int last) {
        return IntStream.range(0, count).mapToObj(i -> i == count - 1 ? last : i).toList();
    }

    /** 写しは捨てても、中身が同じかどうかは分かる。 */
    @Test
    void 大きすぎて写しを残せない値も中身の違いは分かる() {
        RequestRecord base = record(200, returning(FIND, numbers(1_500, 1)),
                returning(LOAD, new Order("A-1", List.of(new Dto(1, "あ".repeat(20_000))))));
        RequestRecord same = record(500, returning(FIND, numbers(1_500, 1)),
                returning(LOAD, new Order("A-1", List.of(new Dto(1, "あ".repeat(20_000))))));
        RecordComparison comparison = RecordComparison.of(base, same);
        assertThat(comparison.differences()).isEmpty();
        assertThat(comparison.outsideCalls()).isTrue();

        RecordComparison changed = RecordComparison.of(base, record(500, returning(FIND, numbers(1_500, 2)),
                returning(LOAD, new Order("A-1", List.of(new Dto(1, "あ".repeat(19_999) + "い"))))));
        assertThat(changed.differences()).extracting(Difference::kind).containsExactly(Kind.VALUE, Kind.VALUE);
        assertThat(changed.differences().getFirst().places()).singleElement().satisfies(place -> {
            assertThat(place.path()).isEmpty();
            assertThat(place.base()).matches("List\\(1500件\\)\\([0-9a-f]{6}\\)").isNotEqualTo(place.target());
        });
        assertThat(changed.differences().getLast().places()).extracting(Place::path).containsExactly("lines[0].name");
    }

    /** 1つのリクエストで残す写しの量にも上限がある。それまでに写した量が違えば、片方だけを写せないことがある。 */
    @Test
    void 片方だけ写しを残せなくても中身の違いは分かる() {
        Call[] filling = Stream.generate(() -> returning(LOAD, numbers(999, 1))).limit(21).toArray(Call[]::new);
        Function<Dto, Call> last = dto -> returning(FIND, new Order("A-1", List.of(dto)));
        RequestRecord full = record(200, Stream.concat(Stream.of(filling), Stream.of(last.apply(new Dto(1, "a"))))
                .toArray(Call[]::new));
        assertThat(full.calls().getLast().snapshot()).isInstanceOf(ValueSnapshot.Omitted.class);
        assertThat(RecordComparison.of(full, record(500, last.apply(new Dto(1, "a")))).differences())
                .extracting(Difference::kind).containsExactly(Kind.CALL);
        assertThat(RecordComparison.of(full, record(500, last.apply(new Dto(1, "b")))).differences())
                .extracting(Difference::kind).containsExactly(Kind.CALL, Kind.VALUE);
    }

    @Test
    void 大きすぎる値でも毎回変わりそうな値だけの違いは後にする() {
        Function<Instant, Call> find = at -> returning(FIND, IntStream.range(0, 1_500)
                .mapToObj(i -> new Row(i, at, List.of())).toList());
        assertThat(suggested(RecordComparison.of(record(200, find.apply(Instant.EPOCH), returning(SAVE, 1)),
                record(409, find.apply(Instant.MAX), returning(SAVE, 2))))).isEqualTo(SAVE);
    }

    private static Call calling(CallTarget target, Object argument, Object value) {
        return recording -> {
            CallRecording call = recording.start(target, "a.Own.tx", false, false, null, new Object[] { argument });
            assertThat(call).isNotNull();
            call.returned(value);
        };
    }

    @Test
    void 繰り返しの回数が違えば引数の同じ呼出しどうしを比べる() {
        RecordComparison comparison = RecordComparison.of(
                record(200, calling(FIND, "a", 1), calling(FIND, "b", 2), calling(FIND, "c", 3)),
                record(200, calling(FIND, "b", 2), calling(FIND, "c", 0)));
        assertThat(comparison.differences()).extracting(RecordComparisonTest::describe).containsExactly(
                "CALL 0:find(java.lang.String)=1 / -", "PRESENCE 2:find(java.lang.String)=3 / 1:find(java.lang.String)=0");
        // 回数が同じなら、引数が違っても、順のまま比べる。
        assertThat(RecordComparison.of(record(200, calling(FIND, "a", 1), calling(FIND, "b", 2)),
                record(200, calling(FIND, "b", 1), calling(FIND, "c", 2))).differences()).isEmpty();
    }

    @Test
    void 続けて行った片方だけの呼出しは1つにまとめ数を添える() {
        assertThat(RecordComparison.of(
                record(200, returning(FIND, 1), returning(SAVE, 1), returning(NOTIFY, 1), returning(AUDIT, 1)),
                record(200, returning(FIND, 1), returning(LOAD, 1))).differences())
                .extracting(RecordComparisonTest::describe, Difference::baseOnly, Difference::targetOnly)
                .containsExactly(tuple("CALL 1:save(java.lang.Object)=1 / 1:load()=1", 3, 1));
    }

    @Test
    void 余分なだけの呼出しではステータスの違いを説明できない() {
        RequestRecord base = record(200, returning(LOAD, 1), returning(FIND, 1));
        assertThat(RecordComparison.of(base, record(500, returning(FIND, 1))).outsideCalls()).isTrue();
        assertThat(RecordComparison.of(base, record(500, returning(LOAD, 1))).outsideCalls()).isFalse();
    }

    /** 途中に余分な呼出しがあってもなくても、同じ候補と違いになる。 */
    @Test
    void 途中に余分な呼出しを足しても候補は変わらない() {
        Random random = new Random(20261226);
        CallTarget[] targets = { FIND, SAVE, NOTIFY, CHARGE };
        for (int n = 0; n < 500; n++) {
            List<Call> base = new ArrayList<>();
            List<Call> target = new ArrayList<>();
            int length = 1 + random.nextInt(5);
            int failing = random.nextInt(length + 1);
            for (int i = 0; i < length; i++) {
                CallTarget each = targets[random.nextInt(targets.length)];
                base.add(calling(each, i, 5));
                if (i < failing) {
                    target.add(calling(each, i, random.nextInt(4) == 0 ? 6 : 5));
                } else if (i == failing) {
                    target.add(throwing(each, new IllegalStateException()));
                }
            }
            RecordComparison plain = compareInside(base, target);
            // 最初の呼出しは、どちらにもある。
            Call extra = returning(LOAD, 1, returning(AUDIT, 1));
            (random.nextBoolean() ? base : target).addFirst(extra);
            RecordComparison widened = compareInside(base, target);
            assertThat(suggested(widened)).as("%d 回目", n).isEqualTo(suggested(plain));
            assertThat(widened.outsideCalls()).isEqualTo(plain.outsideCalls());
            assertThat(comparable(widened)).isEqualTo(comparable(plain));
        }
    }

    private static List<Kind> comparable(RecordComparison comparison) {
        return comparison.differences().stream().map(Difference::kind).filter(kind -> kind != Kind.CALL).toList();
    }

    private static RecordComparison compareInside(List<Call> base, List<Call> target) {
        return RecordComparison.of(record(200, returning(REGISTER, "OK", base.toArray(Call[]::new))),
                record(409, throwing(REGISTER, new IllegalStateException(), target.toArray(Call[]::new))));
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
        return new CallRecord(index, 0, index, target, List.of(), List.of(), RequestInputs.NONE, List.of(),
                new ValueCapture(SecretMask.NONE).result("", "", value).summary(), null,
                value instanceof Exception e ? ThrownException.of(e) : null, null, false, false, false, replaced,
                replaced, false);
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
        return call(index, 0, target, startsTransaction, transactionInside, startsTransaction || transactionInside);
    }

    private static CallRecord call(int index, int depth, CallTarget target, boolean startsTransaction,
            boolean transactionInside, boolean updatable) {
        return new CallRecord(index, depth, index, target, List.of(), List.of(), RequestInputs.NONE, List.of(), null,
                null, null, "tx",
                startsTransaction, transactionInside, updatable, false, false, false);
    }

    @Test
    void 読み取り専用のトランザクションとコントローラに入る前の処理は取り消す場所にしない() {
        RequestRecord template = record(200);
        List<CallRecord> calls = List.of(call(0, REGISTER, true), call(1, 0, FIND, true, false, false),
                call(2, 0, SAVE, false, true, false), call(3, NOTIFY, true));
        RequestRecord base = new RequestRecord(1, template.startedAt(), "POST /", 200, null, false, calls, 0, 1);
        assertThat(RecordComparison.of(base, base).rollbackPoints()).containsExactly(new RollbackPoint(NOTIFY, false));
    }

    /** 監査の記録のように、候補と関係のないものは、後にする。 */
    @Test
    void 取り消す場所は候補の呼出しを囲むものを先にする() {
        CallTarget audit = new CallTarget("a.Audit", "record()");
        CallTarget store = new CallTarget("a.Store", "insert()");
        // 終わる順は、audit、store、register。
        RequestRecord base = recordOf(200,
                new CallRecord(0, 0, 0, audit, List.of(), List.of(), RequestInputs.NONE, List.of(),
                        new ValueCapture(SecretMask.NONE).result("", "", 1).summary(), null, null, null, true, false,
                        true, false, false, false),
                new CallRecord(1, 0, 2, REGISTER, List.of(), List.of(), RequestInputs.NONE, List.of(),
                        new ValueCapture(SecretMask.NONE).result("", "", 1).summary(), null, null, null, false,
                        true, true, false, false, false),
                new CallRecord(2, 1, 1, store, List.of(), List.of(), RequestInputs.NONE, List.of(),
                        new ValueCapture(SecretMask.NONE).result("", "", 1).summary(), null, null, null, false, false,
                        false, false, false, false));
        RequestRecord target = recordOf(409, valued(0, audit, 1, false), valued(1, store, 0, false));
        RecordComparison comparison = RecordComparison.of(base, target);
        assertThat(comparison.differences().getFirst().base().target()).isEqualTo(store);
        assertThat(comparison.rollbackPoints()).containsExactly(new RollbackPoint(REGISTER, true),
                new RollbackPoint(audit, false));
        assertThat(RecordComparison.of(base, base).rollbackPoints()).containsExactly(new RollbackPoint(audit, false),
                new RollbackPoint(REGISTER, true));
    }

    sealed interface Result {

        record Done(String traceId) implements Result {
        }

        record NameTaken(String traceId) implements Result {
        }
    }

    /** 失敗を例外にしない処理。 */
    @Test
    void 戻り値のクラスの違いは値の違いより先に候補にする() {
        RequestRecord base = record(200, returning(FIND, new Dto(1, "a")), returning(SAVE, new Result.Done("x")),
                returning(NOTIFY, Optional.of(new Result.Done("x"))));
        RecordComparison comparison = RecordComparison.of(base, record(409, returning(FIND, new Dto(2, "a")),
                returning(SAVE, new Result.NameTaken("x")), returning(NOTIFY, Optional.of(new Result.NameTaken("x")))));
        assertThat(comparison.differences()).extracting(Difference::kind).containsExactly(Kind.VALUE, Kind.TYPE,
                Kind.TYPE);
        assertThat(comparison.suggested()).isEqualTo(1);
        assertThat(comparison.outsideCalls()).isFalse();
        // クラスが同じか、アプリのクラスでなければ、値の違いとする。
        assertThat(RecordComparison.of(base, record(200, returning(FIND, "a"), returning(SAVE, new Result.Done("y")),
                returning(NOTIFY, Optional.of(1)))).differences()).extracting(Difference::kind)
                .containsExactly(Kind.VALUE, Kind.VALUE, Kind.VALUE);
    }

    private record Row(@Nullable Object id, @Nullable Object at, List<Object> others) {
    }

    @SuppressWarnings("JavaUtilDate") // 対象アプリが使う値のため。
    static Stream<Arguments> 毎回変わりそうな値() {
        String token = "6b1f0a3c9d2e4f58a7b6c5d4e3f2a1b0";
        return Stream.of(
                Arguments.of(Instant.EPOCH, Instant.EPOCH.plusSeconds(1), true),
                Arguments.of(LocalDate.of(2026, 1, 2), LocalDate.of(2026, 1, 3), true),
                Arguments.of(new Date(1), new Date(2), true),
                Arguments.of(new UUID(1, 2), new UUID(1, 3), true),
                Arguments.of(token, token.replace('6', '7'), true),
                Arguments.of(Optional.of(token), Optional.of(token.replace('6', '7')), true),
                Arguments.of(new byte[16], new byte[] { 1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14, 15, 16 }, true),
                Arguments.of(new Row(1, Instant.EPOCH, List.of(token)), new Row(1, Instant.MAX,
                        List.of(token.replace('6', '7'))), true),
                Arguments.of(Map.of(1, Instant.EPOCH), Map.of(1, Instant.MAX), true),
                // 状態の変化かもしれない。
                Arguments.of(new Row(1, null, List.of()), new Row(1, Instant.EPOCH, List.of()), false),
                Arguments.of(new Row(1, Instant.EPOCH, List.of()), new Row(2, Instant.MAX, List.of()), false),
                Arguments.of(new Row(1, 1, List.of(token)), new Row(1, 1, List.of(token, token)), false),
                Arguments.of("alice", "bob", false),
                Arguments.of("とても長い文なので、トークンとは区別する 1", "とても長い文なので、トークンとは区別する 2", false),
                Arguments.of("averylongwordwithoutdigits", "averylongwordwithoutnumber", false),
                Arguments.of(token, token + "0", false),
                Arguments.of(new byte[] { 1 }, new byte[] { 2 }, false),
                Arguments.of(1, 2, false), Arguments.of(Instant.EPOCH, "a", false),
                // 違うところが、写しからは分からない。
                Arguments.of(new Row(Stream.of(1), 1, List.of()), new Row(Stream.of(1), 1, List.of()), false));
    }

    @ParameterizedTest
    @MethodSource("毎回変わりそうな値")
    void 毎回変わりそうな値だけの違いは後にする(Object base, Object target, boolean last) {
        assertThat(ValueDifferences.of(ValueSnapshot.of(base), ValueSnapshot.of(target)).isOnlyVolatile()).isEqualTo(last);
        RecordComparison comparison = RecordComparison.of(record(200, returning(FIND, base), returning(SAVE, 1)),
                record(409, returning(FIND, target), returning(SAVE, 2)));
        assertThat(comparison.suggested()).isEqualTo(last ? 1 : 0);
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
