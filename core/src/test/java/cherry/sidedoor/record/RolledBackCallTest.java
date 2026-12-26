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
import static org.assertj.core.api.Assertions.assertThatNoException;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.never;

import java.util.List;
import java.util.stream.Stream;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.MockedStatic;

/**
 * トランザクションが取消しになっていた呼出しの印。
 *
 * <p>core のテストのクラスパスには {@code spring-tx} がないので、トランザクションの状態は差し替える。実際のトランザクションでの振る舞いは
 * {@code integration} で確かめる。
 */
class RolledBackCallTest {

    private static final String REGISTER = "a.Service.register";

    private static final CallTarget TARGET = new CallTarget("a.Service", "register(java.lang.String)");

    private final RequestRecording recording = new CallRecorder().start("POST /");

    private MockedStatic<CurrentTransaction> transaction;

    @BeforeEach
    void setUp() {
        transaction = mockStatic(CurrentTransaction.class);
        transaction.when(CurrentTransaction::name).thenReturn(REGISTER);
        transaction.when(CurrentTransaction::isRollbackOnly).thenReturn(true);
    }

    @AfterEach
    void tearDown() {
        transaction.close();
    }

    private CallRecording start(String ownTransaction, boolean returnsVoid) {
        CallRecording call = recording.start(TARGET, ownTransaction, returnsVoid, false, new Object[0]);
        assertThat(call).isNotNull();
        return call;
    }

    private List<CallRecord> calls() {
        return recording.toRecord(1, 200).calls();
    }

    @ParameterizedTest
    @ValueSource(booleans = { false, true })
    void 正常に戻った時点で取消しになっていれば印を付ける(boolean returnsVoid) {
        start(REGISTER, returnsVoid).returned("result");
        transaction.when(CurrentTransaction::isRollbackOnly).thenReturn(false);
        start(REGISTER, returnsVoid).returned("result");
        assertThat(calls()).extracting(CallRecord::startsTransaction).containsExactly(true, true);
        assertThat(calls()).extracting(CallRecord::rolledBack).containsExactly(true, false);
    }

    @Test
    void 例外で終わった呼出しには印を付けず調べもしない() {
        start(REGISTER, false).threw(new IllegalStateException("x"));
        assertThat(calls()).singleElement().satisfies(call -> {
            assertThat(call.startsTransaction()).isTrue();
            assertThat(call.rolledBack()).isFalse();
        });
        transaction.verify(CurrentTransaction::isRollbackOnly, never());
    }

    /** 外側の呼出しが始めたトランザクションが取消しになっていても、内側の呼出しには付けない。 */
    @Test
    void トランザクションを始めていない呼出しには印を付けず調べもしない() {
        CallRecording outer = start(REGISTER, false);
        start("a.Repository.save", false).returned("result");
        start(REGISTER, false).returned("オーバーロードしたメソッド");
        transaction.when(CurrentTransaction::name).thenReturn(null);
        start("a.Service.find", false).returned("トランザクションの外");
        transaction.verify(CurrentTransaction::isRollbackOnly, never());

        outer.returned("result");
        assertThat(calls()).extracting(CallRecord::rolledBack).containsExactly(true, false, false, false);
    }

    static Stream<Throwable> 調べる処理の失敗() {
        return Stream.of(new IllegalStateException("トランザクションの外"), new NoClassDefFoundError("missing"),
                new StackOverflowError());
    }

    @ParameterizedTest
    @MethodSource("調べる処理の失敗")
    void 調べられなければ印を付けないだけで結果は残す(Throwable failure) {
        transaction.when(CurrentTransaction::isRollbackOnly).thenThrow(failure);
        CallRecording call = start(REGISTER, false);
        assertThatNoException().isThrownBy(() -> call.returned("result"));
        assertThat(calls()).singleElement().satisfies(each -> {
            assertThat(each.rolledBack()).isFalse();
            assertThat(each.result()).isEqualTo(ValueSummary.of("result"));
            assertThat(each.transaction()).isEqualTo(REGISTER);
        });
    }

    @Test
    void 写しを消しても印は残る() {
        start(REGISTER, false).returned("result");
        assertThat(recording.toRecord(1, 200).withoutSnapshots().calls()).extracting(CallRecord::rolledBack)
                .containsExactly(true);
    }
}
