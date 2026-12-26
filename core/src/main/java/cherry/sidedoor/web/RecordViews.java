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
import com.fasterxml.jackson.annotation.JsonUnwrapped;

import cherry.sidedoor.record.CallRecord;
import cherry.sidedoor.record.RecordComparison;
import cherry.sidedoor.record.RequestInputs;
import cherry.sidedoor.record.RequestRecord;
import cherry.sidedoor.record.ThrownException;
import cherry.sidedoor.stub.StubScript;
import cherry.sidedoor.web.InvocationView.Outcome;

/** 呼出しの記録の応答。 */
final class RecordViews {

    private static final DateTimeFormatter STARTED_AT = DateTimeFormatter.ofPattern("uuuu-MM-dd'T'HH:mm:ss.SSSXXX");

    private RecordViews() {
    }

    /** @param masked 値を隠す、引数や項目の名前 */
    record RecordingView(boolean enabled, List<String> masked) {
    }

    record RecordsView(List<RecordView> records) {

        static RecordsView of(List<RequestRecord> records) {
            return new RecordsView(records.stream().map(RecordView::summary).toList());
        }
    }

    /** {@code calls} は、一覧では出力しない。 */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    record RecordView(long id, String startedAt, String request, int status, @Nullable ThrownView exception,
            @Nullable Boolean truncated, int callCount, @Nullable Boolean stubbed, @Nullable Boolean replaced,
            @Nullable Boolean rolledBack, @Nullable FirstCallView firstCall, RequestInputs inputs,
            @Nullable List<CallView> calls) {

        static RecordView summary(RequestRecord record) {
            return of(record, null);
        }

        static RecordView detail(RequestRecord record) {
            return of(record, record.calls().stream().map(CallView::of).toList());
        }

        private static RecordView of(RequestRecord record, @Nullable List<CallView> calls) {
            boolean stubbed = record.calls().stream().anyMatch(CallRecord::stubbed);
            return new RecordView(record.id(), STARTED_AT.format(record.startedAt()), record.request(),
                    record.status(), ThrownView.of(record.exception()), trueOrNull(record.truncated()),
                    record.calls().size(), trueOrNull(stubbed),
                    stubbed ? record.calls().stream().anyMatch(CallRecord::replaced) : null,
                    trueOrNull(record.calls().stream().anyMatch(CallRecord::rolledBack)),
                    record.calls().isEmpty() ? null : FirstCallView.of(record.mainCall()), record.inputs(), calls);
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
                    call.transaction(), trueOrNull(call.transactionInside()), trueOrNull(call.stubbed()), call.stubbed() ? call.replaced() : null,
                    trueOrNull(call.rolledBack()));
        }
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    record ThrownView(String type, @Nullable String message) {

        static @Nullable ThrownView of(@Nullable ThrownException exception) {
            return exception == null ? null : new ThrownView(exception.type(), exception.message());
        }
    }

    /**
     * 記録から作ったスクリプト。
     *
     * @param registered 同じクラス名とメソッドのスタブが、いま登録されているか
     * @param combined 登録済みのスクリプトに書き足した形。書き足せなければ null
     */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    record ScriptView(@JsonUnwrapped StubScript script, boolean registered, StubScript.@Nullable Form combined) {
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    record ComparisonView(long base, long target, List<DifferenceView> differences, @Nullable Integer suggested,
            @Nullable Boolean outsideCalls, List<RollbackPointView> rollbackPoints) {

        static ComparisonView of(RequestRecord base, RequestRecord target) {
            RecordComparison comparison = RecordComparison.of(base, target);
            return new ComparisonView(base.id(), target.id(),
                    comparison.differences().stream().map(DifferenceView::of).toList(), comparison.suggested(),
                    trueOrNull(comparison.outsideCalls()),
                    comparison.rollbackPoints().stream().map(RollbackPointView::of).toList());
        }
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    record RollbackPointView(String className, String method, @Nullable Boolean transactionInside) {

        static RollbackPointView of(RecordComparison.RollbackPoint point) {
            return new RollbackPointView(point.target().className(), point.target().method(),
                    trueOrNull(point.transactionInside()));
        }
    }

    /**
     * @param places 戻り値の中の、違う場所。なければ null
     * @param morePlaces {@code places} に収まらなかった数。なければ null
     */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    record DifferenceView(RecordComparison.Kind kind, @Nullable CallView base, @Nullable CallView target,
            @Nullable List<PlaceView> places, @Nullable Integer morePlaces) {

        private static final int MAX_PLACES = 10;

        static DifferenceView of(RecordComparison.Difference difference) {
            CallRecord base = difference.base();
            CallRecord target = difference.target();
            List<RecordComparison.Place> places = difference.places();
            return new DifferenceView(difference.kind(), base == null ? null : CallView.of(base),
                    target == null ? null : CallView.of(target),
                    places.isEmpty() ? null : places.stream().limit(MAX_PLACES).map(PlaceView::of).toList(),
                    places.size() > MAX_PLACES ? places.size() - MAX_PLACES : null);
        }
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    record PlaceView(String path, @Nullable String base, @Nullable String target) {

        static PlaceView of(RecordComparison.Place place) {
            return new PlaceView(place.path(), place.base(), place.target());
        }
    }

    /** 当てはまるときだけ出力する項目の値。 */
    private static @Nullable Boolean trueOrNull(boolean value) {
        return value ? true : null;
    }
}
