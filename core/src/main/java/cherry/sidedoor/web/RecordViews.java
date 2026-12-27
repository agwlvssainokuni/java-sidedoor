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

import java.time.format.DateTimeFormatter;
import java.util.List;

import org.jspecify.annotations.Nullable;

import com.fasterxml.jackson.annotation.JsonInclude;

import cherry.sidedoor.generate.RollbackScript;
import cherry.sidedoor.record.CallRecord;
import cherry.sidedoor.record.RecordComparison;
import cherry.sidedoor.record.RecordPairs;
import cherry.sidedoor.record.RecordPairs.Pair;
import cherry.sidedoor.record.RequestRecord;
import cherry.sidedoor.value.ThrownException;
import cherry.sidedoor.value.ValueDifferences.Place;
import cherry.sidedoor.web.InvocationView.Outcome;

/** 呼出しの記録の応答。 */
final class RecordViews {

    private static final DateTimeFormatter STARTED_AT = DateTimeFormatter.ofPattern("uuuu-MM-dd'T'HH:mm:ss.SSSXXX");

    private RecordViews() {
    }

    /** @param masked 値を隠す、引数や項目の名前 */
    record RecordingView(boolean enabled, List<String> masked) {
    }

    /** @param suggested 比べるのに勧める組。なければ null */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    record RecordsView(List<RecordView> records, @Nullable PairView suggested) {

        static RecordsView of(List<RequestRecord> records) {
            RecordPairs pairs = new RecordPairs(records);
            Pair suggested = pairs.suggested();
            return new RecordsView(records.stream().map(record -> RecordView.summary(record, pairs)).toList(),
                    suggested == null ? null : new PairView(suggested.base().id(), suggested.target().id()));
        }
    }

    record PairView(long base, long target) {
    }

    /**
     * {@code calls} は、一覧では出力しない。{@code suggestedBase} と {@code suggestedTarget} は、一覧だけで出力する。
     *
     * @param suggestedBase これを比較先にするときに、勧める基準。なければ null
     * @param suggestedTarget これを基準にするときに、勧める比較先。なければ null
     */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    record RecordView(long id, String startedAt, String request, int status, @Nullable ThrownView exception,
            @Nullable Boolean truncated, int callCount, @Nullable Boolean stubbed, @Nullable Boolean replaced,
            @Nullable Boolean rolledBack, @Nullable FirstCallView firstCall, @Nullable Long suggestedBase,
            @Nullable Long suggestedTarget, @Nullable List<CallView> calls) {

        static RecordView summary(RequestRecord record, RecordPairs pairs) {
            return of(record, idOf(pairs.baseFor(record)), idOf(pairs.targetFor(record)), null);
        }

        static RecordView detail(RequestRecord record) {
            return of(record, null, null, record.calls().stream().map(CallView::of).toList());
        }

        private static @Nullable Long idOf(@Nullable RequestRecord record) {
            return record == null ? null : record.id();
        }

        private static RecordView of(RequestRecord record, @Nullable Long suggestedBase, @Nullable Long suggestedTarget,
                @Nullable List<CallView> calls) {
            boolean stubbed = record.calls().stream().anyMatch(CallRecord::stubbed);
            return new RecordView(record.id(), STARTED_AT.format(record.startedAt()), record.request(),
                    record.status(), ThrownView.of(record.exception()), trueOrNull(record.truncated()),
                    record.calls().size(), trueOrNull(stubbed),
                    stubbed ? record.isReplaced() : null,
                    trueOrNull(record.calls().stream().anyMatch(call -> call.transaction().rolledBack())),
                    record.calls().isEmpty() ? null : FirstCallView.of(record.mainCall()), suggestedBase,
                    suggestedTarget, calls);
        }
    }

    /** 本文の違うリクエストを見分ける手がかりとして添える、リクエストを代表する呼出し。 */
    record FirstCallView(String className, String method, List<String> arguments) {

        static FirstCallView of(CallRecord call) {
            return new FirstCallView(call.target().className(), call.target().method(), call.arguments());
        }
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    record CallView(int index, int depth, String className, String method, List<String> arguments, Outcome outcome,
            @Nullable String result, @Nullable ThrownView exception, @Nullable String transaction,
            @Nullable Boolean transactionInside, @Nullable Boolean stubbed, @Nullable Boolean replaced, @Nullable Boolean rolledBack) {

        static CallView of(CallRecord call) {
            return new CallView(call.index(), call.depth(), call.target().className(), call.target().method(),
                    call.arguments(), call.exception() == null ? Outcome.RETURNED : Outcome.THREW,
                    call.result() == null ? null : call.result().text(), ThrownView.of(call.exception()),
                    call.transaction().name(), trueOrNull(call.transaction().inside()), trueOrNull(call.stubbed()),
                    call.stubbed() ? call.replaced() : null, trueOrNull(call.transaction().rolledBack()));
        }
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    record ThrownView(String type, @Nullable String message) {

        static @Nullable ThrownView of(@Nullable ThrownException exception) {
            return exception == null ? null : new ThrownView(exception.type(), exception.message());
        }
    }

    /**
     * @param argumentsDiffer 引数の値の違うリクエストどうしか。そうでなければ null
     * @param uncompared 結果の中身を比べられなかった呼出し。なければ null
     */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    record ComparisonView(long base, long target, @Nullable Boolean argumentsDiffer, List<DifferenceView> differences, @Nullable Integer suggested,
            @Nullable Boolean outsideCalls, @Nullable List<UncomparedView> uncompared, @Nullable Boolean truncated,
            List<RollbackPointView> rollbackPoints) {

        private static final int MAX_UNCOMPARED = 10;

        static ComparisonView of(RequestRecord base, RequestRecord target) {
            RecordComparison comparison = RecordComparison.of(base, target);
            List<UncomparedView> uncompared = comparison.uncompared().stream().limit(MAX_UNCOMPARED)
                    .map(UncomparedView::of).toList();
            return new ComparisonView(base.id(), target.id(), trueOrNull(target.differsInArguments(base)),
                    comparison.differences().stream().map(DifferenceView::of).toList(), comparison.suggested(),
                    trueOrNull(comparison.outsideCalls()), uncompared.isEmpty() ? null : uncompared,
                    trueOrNull(comparison.truncated()),
                    comparison.rollbackPoints().stream().map(RollbackPointView::of).toList());
        }
    }

    /** @param index 基準の記録の中の、呼び出した順 */
    record UncomparedView(int index, String className, String method, String reason) {

        static UncomparedView of(RecordComparison.Uncompared uncompared) {
            CallRecord call = uncompared.call();
            return new UncomparedView(call.index(), call.target().className(), call.target().method(),
                    uncompared.reason());
        }
    }

    /**
     * @param script そこに登録する、更新だけを取り消すスクリプト
     * @param warnings 登録する前に知らせること
     */
    record RollbackPointView(String className, String method, String script, List<String> warnings) {

        static RollbackPointView of(RecordComparison.RollbackPoint point) {
            RollbackScript rollback = RollbackScript.of(point.transactionInside());
            return new RollbackPointView(point.target().className(), point.target().method(), rollback.script(),
                    rollback.warnings());
        }
    }

    /**
     * @param places 戻り値の中の、違う場所。なければ null
     * @param morePlaces {@code places} に収まらなかった数。なければ null
     * @param baseOnly {@code CALL} で、続けて行った、基準だけの呼出しの数。なければ null
     * @param targetOnly 同じく、比べる記録だけの呼出しの数。なければ null
     */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    record DifferenceView(RecordComparison.Kind kind, @Nullable CallView base, @Nullable CallView target,
            @Nullable List<PlaceView> places, @Nullable Integer morePlaces, @Nullable Integer baseOnly,
            @Nullable Integer targetOnly) {

        private static final int MAX_PLACES = 10;

        static DifferenceView of(RecordComparison.Difference difference) {
            CallRecord base = difference.base();
            CallRecord target = difference.target();
            List<Place> places = difference.places();
            return new DifferenceView(difference.kind(), base == null ? null : CallView.of(base),
                    target == null ? null : CallView.of(target),
                    places.isEmpty() ? null : places.stream().limit(MAX_PLACES).map(PlaceView::of).toList(),
                    positiveOrNull(places.size() - MAX_PLACES), positiveOrNull(difference.baseOnly()),
                    positiveOrNull(difference.targetOnly()));
        }
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    record PlaceView(String path, @Nullable String base, @Nullable String target) {

        static PlaceView of(Place place) {
            return new PlaceView(place.path(), place.base(), place.target());
        }
    }

    private static @Nullable Integer positiveOrNull(int count) {
        return count > 0 ? count : null;
    }

    /** 当てはまるときだけ出力する項目の値。 */
    private static @Nullable Boolean trueOrNull(boolean value) {
        return value ? true : null;
    }
}
