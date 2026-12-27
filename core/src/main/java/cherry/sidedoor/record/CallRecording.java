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

import java.util.List;

import org.jspecify.annotations.Nullable;

import cherry.sidedoor.value.ArgumentChange;
import cherry.sidedoor.value.CapturedArguments;
import cherry.sidedoor.value.ThrownException;
import cherry.sidedoor.value.ValueCapture.Captured;
import cherry.sidedoor.value.ValueSnapshot;
import cherry.sidedoor.value.ValueSummary;

/** 処理中の呼出しの記録。どのメソッドも、例外を投げない。 */
public final class CallRecording {

    private final RequestRecording recording;

    /** 1つ外側の呼出し。 */
    private final @Nullable CallRecording parent;

    private final int depth;

    private final CallTarget target;

    private final List<String> arguments;

    private final List<ValueSnapshot> argumentValues;

    private final RequestInputs inputs;

    /** 元の引数。呼出しが終わったら手放す。 */
    private @Nullable CapturedArguments captured;

    private List<ArgumentChange> argumentChanges = List.of();

    private final boolean returnsVoid;

    private final TransactionTrace transaction;

    private final boolean stubbed;

    /** スタブが結果を差し替えたか。 */
    private boolean replaced;

    /** 終わった順。終わっていなければ -1。 */
    private int finishOrder = -1;

    private @Nullable ValueSummary result;

    private @Nullable ValueSnapshot snapshot;

    private @Nullable ThrownException exception;

    CallRecording(RequestRecording recording, @Nullable CallRecording parent, CallTarget target,
            CapturedArguments captured, RequestInputs inputs, boolean returnsVoid, TransactionTrace transaction,
            boolean stubbed) {
        this.recording = recording;
        this.parent = parent;
        this.depth = parent == null ? 0 : parent.depth + 1;
        this.target = target;
        this.captured = captured;
        this.arguments = captured.summaries();
        this.argumentValues = captured.snapshots();
        this.inputs = inputs;
        this.returnsVoid = returnsVoid;
        this.transaction = transaction;
        this.stubbed = stubbed;
        this.replaced = stubbed;
    }

    /** スタブが、元の処理の結果をそのまま渡した。{@link #returned} か {@link #threw} より先に呼ぶ。 */
    public void passedThrough() {
        replaced = false;
    }

    /** 正常に戻った。 */
    public void returned(@Nullable Object value) {
        try {
            transaction.returned();
            argumentChanges = argumentChanges();
            if (returnsVoid) {
                recording.finish(this, null, null, null);
            } else {
                Captured captured = recording.captureResult(target, value);
                recording.finish(this, captured.summary(), captured.snapshot(), null);
            }
        } catch (Throwable e) {
            // 記録に残らないだけで、元の処理は続ける。
        }
    }

    /** 元の処理が書き換えた引数の項目。調べられなければ、ほかの項目は残せるよう、ないものとする。 */
    private List<ArgumentChange> argumentChanges() {
        try {
            return captured == null ? List.of() : captured.changes();
        } catch (Throwable e) {
            return List.of();
        }
    }

    /** 例外を投げた。 */
    public void threw(Throwable thrown) {
        try {
            transaction.threw();
            recording.finish(this, null, recording.contentsOf(thrown), recording.thrown(thrown));
        } catch (Throwable e) {
            // 記録に残らないだけで、元の処理は続ける。
        }
    }

    void finish(int finishOrder, @Nullable ValueSummary result, @Nullable ValueSnapshot snapshot,
            @Nullable ThrownException exception) {
        this.finishOrder = finishOrder;
        this.captured = null;
        this.result = result;
        this.snapshot = snapshot;
        this.exception = exception;
    }

    boolean isFinished() {
        return finishOrder >= 0;
    }

    @Nullable CallRecording parent() {
        return parent;
    }

    TransactionTrace transaction() {
        return transaction;
    }

    CallRecord toRecord(int index) {
        return new CallRecord(index, depth, finishOrder, target, arguments, argumentValues, inputs, argumentChanges,
                result, snapshot, exception, transaction.toUse(), stubbed, replaced);
    }
}
