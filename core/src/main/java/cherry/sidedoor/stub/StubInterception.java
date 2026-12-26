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
import cherry.sidedoor.script.OriginalCall;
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
     * スタブがあればその値を返し、なければ元の処理を行う。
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
        Stub stub = invocation == null ? null : invocation.nearest(stubs);
        CallRecording call = recording == null ? null : startCall(recording, pjp, signature, stub != null);
        if (call == null) {
            return proceed(pjp, invocation, stub, null);
        }
        Object result;
        try {
            result = proceed(pjp, invocation, stub, call);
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

    private @Nullable Object proceed(ProceedingJoinPoint pjp, @Nullable Invocation invocation, @Nullable Stub stub,
            @Nullable CallRecording call) throws Throwable {
        return invocation == null || stub == null ? pjp.proceed()
                : execute(stub, invocation, pjp::proceed, pjp.getArgs(), call);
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
                    isVoid(method.getReturnType()), stubbed, pjp.getArgs());
        } catch (Throwable e) {
            return null;
        }
    }

    /** @param call 記録しないときは null */
    private @Nullable Object execute(Stub stub, Invocation invocation, OriginalCall original,
            @Nullable Object[] args, @Nullable CallRecording call) throws Throwable {
        stub.countRun();
        String name = stub.className() + "#" + stub.notation();
        LOG.trace("スタブを実行します: {} args={}", name, args);
        RecordedProceed recorded = call == null ? null : new RecordedProceed(original, call);
        OriginalCall proceed = recorded == null ? original : recorded;
        try {
            MethodParameter returnType = invocation.returnType(stub);
            Object result = null;
            if (isVoid(returnType.getParameterType())) {
                scriptEvaluator.execute(stub.script(), proceed, args);
                if (recorded != null) {
                    recorded.finished();
                }
            } else {
                ScriptResult scripted = scriptEvaluator.evaluate(stub.script(), proceed, args);
                if (scripted.original()) {
                    // 遅延読込みを起こさないよう、変換せず、ログにも値を出さない。
                    LOG.trace("元の処理の値をそのまま返します: {}", name);
                    if (recorded != null) {
                        recorded.passedValue();
                    }
                    return scripted.value();
                }
                result = valueConverter.convert(scripted.value(), returnType);
            }
            LOG.trace("スタブの値を返します: {} result={}", name, result);
            return result;
        } catch (ScriptException e) {
            Throwable hostException = e.hostException();
            if (hostException != null) {
                LOG.trace("スタブが例外を投げました: {}", name, hostException);
                if (recorded != null) {
                    recorded.threw(hostException);
                }
                throw hostException;
            }
            throw new StubExecutionException("スタブを実行できません: %s: %s".formatted(name, e.getMessage()), e);
        } catch (ValueConversionException e) {
            throw new StubExecutionException("スタブの値を返せません: %s: %s".formatted(name, e.getMessage()), e);
        }
    }

    private static boolean isVoid(Class<?> returnType) {
        return returnType == void.class || returnType == Void.class;
    }
}
