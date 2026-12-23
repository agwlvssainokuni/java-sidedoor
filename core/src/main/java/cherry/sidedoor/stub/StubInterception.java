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
import java.lang.reflect.Proxy;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;

import org.aspectj.lang.ProceedingJoinPoint;
import org.aspectj.lang.reflect.MethodSignature;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.aop.support.AopUtils;
import org.springframework.core.MethodParameter;

import cherry.sidedoor.resolve.TypeHierarchy;
import cherry.sidedoor.script.OriginalCall;
import cherry.sidedoor.script.ScriptEvaluator;
import cherry.sidedoor.script.ScriptException;
import cherry.sidedoor.script.ScriptResult;
import cherry.sidedoor.script.ValueConversionException;
import cherry.sidedoor.script.ValueConverter;

/**
 * 横取りしたメソッドの戻り値を、登録されたスタブで差し替える。
 *
 * <p>対象アプリは、横取り点を宣言した {@code @Around} アドバイスから {@link #around} を呼ぶ。
 */
public class StubInterception {

    private static final Logger LOG = LoggerFactory.getLogger(StubInterception.class);

    private final StubRegistry registry;

    private final ScriptEvaluator scriptEvaluator;

    private final ValueConverter valueConverter;

    public StubInterception(StubRegistry registry, ScriptEvaluator scriptEvaluator, ValueConverter valueConverter) {
        this.registry = registry;
        this.scriptEvaluator = scriptEvaluator;
        this.valueConverter = valueConverter;
    }

    /**
     * スタブがあればその値を返し、なければ元の処理を行う。
     *
     * @throws Throwable 元の処理が投げた例外、またはスタブのスクリプトが投げた Java の例外
     */
    public @Nullable Object around(ProceedingJoinPoint pjp) throws Throwable {
        Collection<Stub> stubs = registry.all();
        if (stubs.isEmpty() || !(pjp.getSignature() instanceof MethodSignature signature)) {
            return pjp.proceed();
        }
        Invocation invocation = Invocation.of(signature.getMethod(), pjp.getTarget(), pjp.getThis());
        Stub stub = invocation.nearest(stubs);
        return stub == null ? pjp.proceed() : execute(stub, invocation, pjp::proceed, pjp.getArgs());
    }

    private @Nullable Object execute(Stub stub, Invocation invocation, OriginalCall original,
            @Nullable Object[] args) throws Throwable {
        String name = stub.className() + "#" + stub.notation();
        LOG.trace("スタブを実行します: {} args={}", name, args);
        try {
            MethodParameter returnType = invocation.returnType(stub);
            Object result = null;
            if (isVoid(returnType)) {
                scriptEvaluator.execute(stub.script(), original, args);
            } else {
                ScriptResult scripted = scriptEvaluator.evaluate(stub.script(), original, args);
                if (scripted.original()) {
                    // 遅延読込みを起こさないよう、変換せず、ログにも値を出さない。
                    LOG.trace("元の処理の値をそのまま返します: {}", name);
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
                throw hostException;
            }
            throw new StubExecutionException("スタブを実行できません: %s: %s".formatted(name, e.getMessage()), e);
        } catch (ValueConversionException e) {
            throw new StubExecutionException("スタブの値を返せません: %s: %s".formatted(name, e.getMessage()), e);
        }
    }

    private static boolean isVoid(MethodParameter returnType) {
        return returnType.getParameterType() == void.class || returnType.getParameterType() == Void.class;
    }

    /**
     * 横取りした呼出し。
     *
     * @param method 呼出しの対象のクラスで、実際に動くメソッド
     * @param proxy プロキシ。静的メソッドのときは null
     */
    private record Invocation(Method method, Class<?> targetClass, @Nullable Object proxy) {

        static Invocation of(Method method, @Nullable Object target, @Nullable Object proxy) {
            Object receiver = target != null ? target : proxy;
            Class<?> targetClass = receiver != null ? receiver.getClass() : method.getDeclaringClass();
            return new Invocation(AopUtils.getMostSpecificMethod(method, targetClass), targetClass, proxy);
        }

        /** この呼出しに合うスタブのうち、登録時のクラスが呼出しの対象のクラスに最も近いもの。 */
        @Nullable Stub nearest(Collection<Stub> stubs) {
            List<Stub> applicable = stubs.stream().filter(this::accepts).toList();
            if (applicable.size() <= 1) {
                return applicable.isEmpty() ? null : applicable.getFirst();
            }
            List<Class<?>> order = TypeHierarchy.of(targetClass,
                    proxy == null ? new Class<?>[0] : proxy.getClass().getInterfaces());
            return applicable.stream().min(Comparator.comparingInt(stub -> order.indexOf(stub.type()))).orElseThrow();
        }

        /** 総称型の親やインタフェースでは引数型が異なることがあるため、対象のクラスで実際に動くメソッドにそろえて比べる。 */
        private boolean accepts(Stub stub) {
            Method stubbed = stub.method();
            return stubbed.getName().equals(method.getName())
                    && stubbed.getParameterCount() == method.getParameterCount()
                    && isInstanceOf(stub.type())
                    && AopUtils.getMostSpecificMethod(stubbed, targetClass).equals(method);
        }

        private boolean isInstanceOf(Class<?> type) {
            return type.isAssignableFrom(targetClass) || type.isInstance(proxy);
        }

        /** 対象がさらに JDK プロキシのときは、総称型の情報を持つ、登録時のメソッドの宣言を使う。 */
        MethodParameter returnType(Stub stub) {
            Method declared = Proxy.isProxyClass(method.getDeclaringClass()) ? stub.method() : method;
            return new MethodParameter(declared, -1).withContainingClass(targetClass);
        }
    }
}
