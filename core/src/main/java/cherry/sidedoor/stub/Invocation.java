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

import org.jspecify.annotations.Nullable;
import org.springframework.core.MethodParameter;

import cherry.sidedoor.resolve.MethodSelection;
import cherry.sidedoor.resolve.TypeHierarchy;

/**
 * 横取りした呼出し。
 *
 * @param method 呼出しの対象のクラスで、実際に動くメソッド
 * @param targetClass 呼出しの対象のクラス
 * @param proxyClass プロキシのクラス。静的メソッドのときは null
 */
record Invocation(Method method, Class<?> targetClass, @Nullable Class<?> proxyClass) {

    static Invocation of(Method method, @Nullable Object target, @Nullable Object proxy) {
        Object receiver = target != null ? target : proxy;
        Class<?> targetClass = receiver != null ? receiver.getClass() : method.getDeclaringClass();
        return new Invocation(MethodSelection.specific(method, targetClass), targetClass,
                proxy == null ? null : proxy.getClass());
    }

    /**
     * この呼出しに合うスタブを、動かす順に並べたもの。名前のないものを最後にする。その中では、登録時のクラスが呼出しの対象のクラスに
     * 近いものを先にし、同じクラスのものは {@link StubRegistry#ORDER} の順にする。
     */
    List<Stub> chain(Collection<Stub> stubs) {
        List<Stub> applicable = stubs.stream().filter(stub -> accepts(stub.type(), stub.method())).toList();
        if (applicable.size() <= 1) {
            return applicable;
        }
        List<Class<?>> order = types();
        return applicable.stream().sorted(Comparator.comparing((Stub stub) -> stub.name().isEmpty())
                .thenComparingInt(stub -> order.indexOf(stub.type())).thenComparing(StubRegistry.ORDER)).toList();
    }

    /** 呼出しの対象の型を、近い順に並べたもの。 */
    List<Class<?>> types() {
        return TypeHierarchy.of(targetClass, proxyClass == null ? new Class<?>[0] : proxyClass.getInterfaces());
    }

    /**
     * 指定したクラスとメソッドに登録したスタブが、この呼出しに合うか。
     *
     * <p>総称型の親やインタフェースでは引数型が異なることがあるため、対象のクラスで実際に動くメソッドにそろえて比べる。
     */
    boolean accepts(Class<?> type, Method stubbed) {
        return stubbed.getName().equals(method.getName())
                && stubbed.getParameterCount() == method.getParameterCount()
                && isInstanceOf(type)
                && MethodSelection.specific(stubbed, targetClass).equals(method);
    }

    private boolean isInstanceOf(Class<?> type) {
        return type.isAssignableFrom(targetClass) || (proxyClass != null && type.isAssignableFrom(proxyClass));
    }

    /** 対象が JDK プロキシやラムダ式のときは、総称型の情報を持つ、登録時のメソッドの宣言を使う。 */
    MethodParameter returnType(Stub stub) {
        Class<?> declaring = method.getDeclaringClass();
        Method declared = Proxy.isProxyClass(declaring) || declaring.isHidden() ? stub.method() : method;
        return new MethodParameter(declared, -1).withContainingClass(targetClass);
    }
}
