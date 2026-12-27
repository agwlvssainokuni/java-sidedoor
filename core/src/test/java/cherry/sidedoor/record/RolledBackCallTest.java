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
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;

import java.util.List;
import java.util.function.Consumer;
import java.util.stream.Stream;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.mockito.MockedStatic;

import cherry.sidedoor.value.SecretMask;
import cherry.sidedoor.value.ValueCapture;

/**
 * トランザクションが取消しになっていた呼出しの印と、更新できるトランザクションの見分け。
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
        CallRecording call = recording.start(TARGET, ownTransaction, returnsVoid, false, null, new Object[0]);
        assertThat(call).isNotNull();
        return call;
    }

    private List<CallRecord> calls() {
        return recording.toRecord(1, 200).calls();
    }

    private List<TransactionUse> uses() {
        return calls().stream().map(CallRecord::transaction).toList();
    }

    @ParameterizedTest
    @ValueSource(booleans = { false, true })
    void 正常に戻った時点で取消しになっていれば印を付ける(boolean returnsVoid) {
        start(REGISTER, returnsVoid).returned("result");
        transaction.when(CurrentTransaction::isRollbackOnly).thenReturn(false);
        start(REGISTER, returnsVoid).returned("result");
        assertThat(uses()).extracting(TransactionUse::starts).containsExactly(true, true);
        assertThat(uses()).extracting(TransactionUse::rolledBack).containsExactly(true, false);
    }

    @Test
    void 例外で終わった呼出しには印を付けず調べもしない() {
        start(REGISTER, false).threw(new IllegalStateException("x"));
        assertThat(uses()).singleElement().satisfies(use -> {
            assertThat(use.starts()).isTrue();
            assertThat(use.rolledBack()).isFalse();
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
        assertThat(uses()).extracting(TransactionUse::rolledBack).containsExactly(true, false, false, false);
    }

    /** 今のトランザクションが終わったときに知らせる先。知らせてから次を始める。 */
    private Consumer<Boolean> completion() {
        ArgumentCaptor<Consumer<Boolean>> listener = ArgumentCaptor.captor();
        transaction.verify(() -> CurrentTransaction.onCompletion(listener.capture()), atLeastOnce());
        return listener.getValue();
    }

    private void active(boolean active) {
        transaction.when(CurrentTransaction::name).thenReturn(null);
        transaction.when(CurrentTransaction::isActive).thenReturn(active);
    }

    @ParameterizedTest
    @ValueSource(booleans = { false, true })
    void 中で始まったトランザクションが取り消されれば始まったメソッドに印を付ける(boolean cancelled) {
        active(false);
        CallRecording outer = start("a.Controller.post", false);
        CallRecording inner = start(REGISTER, false);
        active(true);
        start("a.Repository.find", false).returned("result");
        start("a.Repository.save", false).returned("result");
        transaction.verify(() -> CurrentTransaction.onCompletion(any()), times(1));
        completion().accept(cancelled);
        active(false);
        inner.returned("result");
        outer.returned("result");
        assertThat(uses()).extracting(TransactionUse::inside).containsExactly(false, true, false, false);
        assertThat(uses()).extracting(TransactionUse::starts).containsOnly(false);
        assertThat(uses()).extracting(TransactionUse::rolledBack).containsExactly(false, cancelled, false, false);
        transaction.verify(CurrentTransaction::isRollbackOnly, never());
    }

    @Test
    void 中で続けて始まったトランザクションのどれかが取り消されれば印を付ける() {
        active(false);
        CallRecording outer = start(REGISTER, false);
        for (boolean cancelled : List.of(true, false)) {
            active(true);
            start("a.Repository.save", false).returned("result");
            completion().accept(cancelled);
            active(false);
        }
        transaction.verify(() -> CurrentTransaction.onCompletion(any()), times(2));
        outer.returned("result");
        assertThat(uses()).extracting(TransactionUse::rolledBack).containsExactly(true, false, false);
    }

    /** 外側の呼出しの前から動いていたか、内側の呼出しが自分で始めた。 */
    @Test
    void 外側の呼出しの中で始まっていなければ中で始まったとみなさない() {
        active(true);
        CallRecording outer = start("a.Service.find", false);
        start("a.Repository.find", false).returned("result");
        outer.returned("result");

        active(false);
        CallRecording other = start("a.Service.enroll", false);
        transaction.when(CurrentTransaction::name).thenReturn(REGISTER);
        transaction.when(CurrentTransaction::isActive).thenReturn(true);
        start(REGISTER, false).returned("result");
        other.returned("result");
        assertThat(uses()).extracting(TransactionUse::inside).containsOnly(false);
        transaction.verify(() -> CurrentTransaction.onCompletion(any()), never());
    }

    @Test
    void 中で始まったトランザクションが取り消されても例外で終わった呼出しには印を付けない() {
        active(false);
        CallRecording outer = start(REGISTER, false);
        active(true);
        start("a.Repository.save", false).returned("result");
        completion().accept(true);
        outer.threw(new IllegalStateException("x"));
        assertThat(uses()).extracting(TransactionUse::inside).containsExactly(true, false);
        assertThat(uses()).extracting(TransactionUse::rolledBack).containsOnly(false);
    }

    @ParameterizedTest
    @MethodSource("調べる処理の失敗")
    void 終わりを知れなくても中で始まったことと呼出しは残す(Throwable failure) {
        transaction.when(() -> CurrentTransaction.onCompletion(any())).thenThrow(failure);
        active(false);
        CallRecording outer = start(REGISTER, false);
        active(true);
        start("a.Repository.save", false).returned("result");
        outer.returned("result");
        assertThat(uses()).extracting(TransactionUse::inside).containsExactly(true, false);
        assertThat(uses()).extracting(TransactionUse::rolledBack).containsOnly(false);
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
            assertThat(each.transaction().rolledBack()).isFalse();
            assertThat(each.result()).isEqualTo(new ValueCapture(SecretMask.NONE).result("", "", "result").summary());
            assertThat(each.transaction().name()).isEqualTo(REGISTER);
        });
    }

    @ParameterizedTest
    @ValueSource(booleans = { false, true })
    void 始めたトランザクションが読み取り専用でなければ更新できるとみなす(boolean readOnly) {
        transaction.when(CurrentTransaction::isReadOnly).thenReturn(readOnly);
        start(REGISTER, false).returned("result");
        assertThat(uses()).extracting(TransactionUse::updatable).containsExactly(!readOnly);
    }

    @ParameterizedTest
    @CsvSource({ "true, true, false", "true, false, true", "false, true, true" })
    void 中で続けて始まったトランザクションのどれかが読み取り専用でなければ更新できるとみなす(boolean first, boolean second,
            boolean updatable) {
        active(false);
        CallRecording outer = start(REGISTER, false);
        for (boolean readOnly : List.of(first, second)) {
            active(true);
            transaction.when(CurrentTransaction::isReadOnly).thenReturn(readOnly);
            start("a.Repository.find", false).returned("result");
            completion().accept(false);
            active(false);
        }
        outer.returned("result");
        assertThat(uses()).extracting(TransactionUse::updatable).containsExactly(updatable, false, false);
    }

    @Test
    void 写しを消しても印は残る() {
        start(REGISTER, false).returned("result");
        assertThat(recording.toRecord(1, 200).withoutSnapshots().calls())
                .extracting(call -> call.transaction().rolledBack()).containsExactly(true);
    }
}
