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

package cherry.sidedoor.stub;

import java.lang.reflect.Method;
import java.util.Collection;
import java.util.List;

import org.aspectj.lang.ProceedingJoinPoint;
import org.aspectj.lang.reflect.MethodSignature;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.aop.support.AopUtils;
import org.springframework.core.MethodParameter;
import org.springframework.util.ClassUtils;

import cherry.sidedoor.record.CallRecorder;
import cherry.sidedoor.record.CallRecording;
import cherry.sidedoor.record.RequestRecording;
import cherry.sidedoor.script.ScriptEvaluator;
import cherry.sidedoor.script.ScriptException;
import cherry.sidedoor.script.ScriptResult;
import cherry.sidedoor.script.ValueConversionException;
import cherry.sidedoor.script.ValueConverter;

/**
 * 横取りしたメソッドの戻り値を、登録されたスタブで差し替える。記録の対象のリクエストの中なら、呼出しを記録する。
 *
 * <p>対象アプリは、横取り点を宣言した {@code @Around} アドバイスから {@link #around} を呼ぶ。
 */
public class StubInterception {

    private static final Logger LOG = LoggerFactory.getLogger(StubInterception.class);

    private static final String NO_VALUE = "スクリプトが値を返していません。null を返すなら null と書いてください。"
            + "条件に合わないときは proceed() を最後の式にしてください";

    private final StubRegistry registry;

    private final ScriptEvaluator scriptEvaluator;

    private final ValueConverter valueConverter;

    private final CallRecorder recorder;

    private final StubTargets targets = new StubTargets();

    /** 呼出しを記録しないものを作る。 */
    public StubInterception(StubRegistry registry, ScriptEvaluator scriptEvaluator, ValueConverter valueConverter) {
        this(registry, scriptEvaluator, valueConverter, new CallRecorder());
    }

    public StubInterception(StubRegistry registry, ScriptEvaluator scriptEvaluator, ValueConverter valueConverter,
            CallRecorder recorder) {
        this.registry = registry;
        this.scriptEvaluator = scriptEvaluator;
        this.valueConverter = valueConverter;
        this.recorder = recorder;
    }

    /**
     * スタブがあればその値を返し、なければ元の処理を行う。複数あれば順に動かし、スクリプトの {@code proceed()} で次へ進む。
     *
     * @throws Throwable 元の処理が投げた例外、またはスタブのスクリプトが投げた Java の例外
     */
    public @Nullable Object around(ProceedingJoinPoint pjp) throws Throwable {
        Collection<Stub> stubs = registry.all();
        RequestRecording recording = recorder.current();
        if ((stubs.isEmpty() && recording == null) || !(pjp.getSignature() instanceof MethodSignature signature)) {
            return pjp.proceed();
        }
        Invocation invocation = stubs.isEmpty() ? null : invocation(pjp, signature);
        List<Stub> chain = invocation == null ? List.of() : invocation.chain(stubs);
        CallRecording call = recording == null ? null : startCall(recording, pjp, signature, !chain.isEmpty());
        if (call == null) {
            return proceed(pjp, invocation, chain, null);
        }
        Object result;
        try {
            result = proceed(pjp, invocation, chain, call);
        } catch (Throwable e) {
            call.threw(e);
            throw e;
        }
        call.returned(result);
        return result;
    }

    private static Invocation invocation(ProceedingJoinPoint pjp, MethodSignature signature) {
        return Invocation.of(signature.getMethod(), pjp.getTarget(), pjp.getThis());
    }

    private @Nullable Object proceed(ProceedingJoinPoint pjp, @Nullable Invocation invocation, List<Stub> chain,
            @Nullable CallRecording call) throws Throwable {
        if (invocation == null || chain.isEmpty()) {
            return pjp.proceed();
        }
        Chain running = new Chain(chain, invocation, pjp);
        try {
            return running.run(0);
        } finally {
            running.countSkipped();
            if (call != null && !running.replaced) {
                call.passedThrough();
            }
        }
    }

    /** 記録を始める。何が起きても、記録しないだけで、元の処理は続ける。 */
    private @Nullable CallRecording startCall(RequestRecording recording, ProceedingJoinPoint pjp,
            MethodSignature signature, boolean stubbed) {
        try {
            Method method = signature.getMethod();
            Object target = pjp.getTarget();
            // @Transactional が付ける名前と同じ形にする。
            String ownTransaction = ClassUtils.getQualifiedMethodName(method,
                    target == null ? null : AopUtils.getTargetClass(target));
            return recording.start(targets.of(invocation(pjp, signature)), ownTransaction,
                    isVoid(method.getReturnType()), stubbed, signature.getParameterNames(), pjp.getArgs());
        } catch (Throwable e) {
            return null;
        }
    }

    /** 1回の呼出しで、順に動かすスタブ。 */
    private final class Chain {

        private final List<Stub> stubs;

        private final Invocation invocation;

        private final ProceedingJoinPoint pjp;

        /** どれかのスタブが、結果を差し替えたか。失敗したときも、元の処理の結果ではないので含める。 */
        private boolean replaced;

        /** 動かしたスタブの数。 */
        private int reached;

        Chain(List<Stub> stubs, Invocation invocation, ProceedingJoinPoint pjp) {
            this.stubs = stubs;
            this.invocation = invocation;
            this.pjp = pjp;
        }

        /** 指定した位置のスタブを動かす。スタブがなければ、元の処理を行う。 */
        @Nullable Object run(int position) throws Throwable {
            if (position == stubs.size()) {
                return pjp.proceed();
            }
            reached = Math.max(reached, position + 1);
            Stub stub = stubs.get(position);
            ObservedProceed next = new ObservedProceed(() -> run(position + 1));
            try {
                Object result = execute(stub, invocation, next, pjp.getArgs());
                countReplaced(stub, next);
                return result;
            } catch (Throwable e) {
                if (e instanceof StubExecutionException failure && failure.isFailureOf(stub)) {
                    // 対象アプリが例外を捕まえると、理由がどこにも出ないので、ログにも残す。
                    LOG.warn("{}", failure.getMessage());
                    stub.countFailed(failure.reason());
                    replaced = true;
                } else {
                    countReplaced(stub, next);
                }
                throw e;
            }
        }

        private void countReplaced(Stub stub, ObservedProceed next) {
            if (next.replaced()) {
                stub.countReplaced();
                replaced = true;
            }
        }

        /** 先のスタブが次へ進まなかったので、動かなかったものを数える。 */
        void countSkipped() {
            stubs.subList(reached, stubs.size()).forEach(Stub::countSkipped);
        }
    }

    /** @param next スクリプトの {@code proceed()} で動かすもの */
    private @Nullable Object execute(Stub stub, Invocation invocation, ObservedProceed next, @Nullable Object[] args)
            throws Throwable {
        stub.countRun();
        LOG.trace("スタブを実行します: {} args={}", stub, args);
        try {
            MethodParameter returnType = invocation.returnType(stub);
            Object result = null;
            if (isVoid(returnType.getParameterType())) {
                scriptEvaluator.execute(stub.script(), next, args);
                next.finished();
            } else {
                ScriptResult scripted = scriptEvaluator.evaluate(stub.script(), next, args);
                if (scripted.original()) {
                    // 遅延読込みを起こさないよう、変換せず、ログにも値を出さない。
                    LOG.trace("proceed() の値をそのまま返します: {}", stub);
                    next.passedValue();
                    return scripted.value();
                }
                if (scripted.undefined()) {
                    // 条件に合わないときの proceed() の書き忘れを、null に見せない。
                    throw new StubExecutionException(stub, NO_VALUE, null);
                }
                result = valueConverter.convert(scripted.value(), returnType);
            }
            LOG.trace("スタブの値を返します: {} result={}", stub, result);
            return result;
        } catch (ScriptException e) {
            Throwable hostException = e.hostException();
            if (hostException != null) {
                LOG.trace("スタブが例外を投げました: {}", stub, hostException);
                next.threw(hostException);
                throw hostException;
            }
            throw new StubExecutionException(stub, "スクリプトを実行できません: " + e.getMessage(), e);
        } catch (ValueConversionException e) {
            throw new StubExecutionException(stub, "値を戻り値の型に変換できません: " + e.getMessage(), e);
        }
    }

    private static boolean isVoid(Class<?> returnType) {
        return returnType == void.class || returnType == Void.class;
    }
}
