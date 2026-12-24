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

package cherry.sidedoor.invoke;

import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.Arrays;
import java.util.stream.Stream;

import org.jspecify.annotations.Nullable;
import org.springframework.aop.framework.Advised;
import org.springframework.aop.framework.AopProxyUtils;
import org.springframework.aop.support.AopUtils;

import cherry.sidedoor.resolve.MethodSelection;

/**
 * リフレクションで呼び出すメソッドとオブジェクト。
 *
 * @param object 静的メソッドのときは null
 */
record InvocationTarget(Method method, @Nullable Object object) {

    /**
     * アスペクトが効くよう、できるだけプロキシに対して呼び出す。プロキシで横取りできないメソッド(private、final など)を
     * プロキシに対して呼ぶと、初期化されていないフィールドを参照するため、内側の実体に対して呼び出す。
     */
    static InvocationTarget select(Method method, @Nullable Object bean) {
        if (bean == null) {
            return new InvocationTarget(method, null);
        }
        if (AopUtils.isCglibProxy(bean)) {
            // CGLIB のプロキシのクラスは、横取りできるメソッドをすべてオーバーライドしている。総称型の親のメソッドは、
            // 引数型が異なることがあるため、実装クラスでのメソッドにそろえて比べる。実装が final でも、引数型の違う bridge を
            // 横取りできることがあるので、元のメソッドでも比べる。
            Method specific = MethodSelection.specific(method, bean.getClass());
            boolean intercepted = MethodSelection.isVisible(specific, bean.getClass())
                    && Stream.of(bean.getClass().getDeclaredMethods())
                            .anyMatch(each -> isSameSignature(each, specific) || isSameSignature(each, method));
            return new InvocationTarget(method, intercepted ? bean : unwrap(bean));
        }
        if (AopUtils.isJdkDynamicProxy(bean)) {
            Method interfaceMethod = findInterfaceMethod(method, bean);
            return interfaceMethod == null ? new InvocationTarget(method, unwrap(bean))
                    : new InvocationTarget(interfaceMethod, bean);
        }
        return new InvocationTarget(method, bean);
    }

    /** JDK プロキシが実装するインタフェースから、対応するメソッドを探す。 */
    private static @Nullable Method findInterfaceMethod(Method method, Object proxy) {
        Class<?> targetClass = AopProxyUtils.ultimateTargetClass(proxy);
        Method specific = MethodSelection.specific(method, targetClass);
        return Stream.of(proxy.getClass().getInterfaces())
                .flatMap(type -> Stream.of(type.getMethods()))
                .filter(each -> each.getName().equals(method.getName())
                        && each.getParameterCount() == method.getParameterCount()
                        && !Modifier.isStatic(each.getModifiers()))
                .filter(each -> MethodSelection.specific(each, targetClass).equals(specific))
                .findFirst().orElse(null);
    }

    @SuppressWarnings("ReferenceEquality") // 同じオブジェクトかどうかを調べる
    private static Object unwrap(Object proxy) {
        Object current = proxy;
        try {
            while (current instanceof Advised advised) {
                Object target = advised.getTargetSource().getTarget();
                if (target == null) {
                    break;
                }
                current = target;
            }
        } catch (Exception e) {
            throw new IllegalStateException("プロキシの実体を取得できません: " + proxy.getClass().getName(), e);
        }
        if (current == proxy) {
            throw new IllegalStateException("プロキシの実体を取得できません: " + proxy.getClass().getName());
        }
        return current;
    }

    private static boolean isSameSignature(Method a, Method b) {
        return a.getName().equals(b.getName()) && Arrays.equals(a.getParameterTypes(), b.getParameterTypes());
    }
}
