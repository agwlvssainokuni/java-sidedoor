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

package cherry.sidedoor.resolve;

import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.stream.Stream;

import org.jspecify.annotations.Nullable;
import org.springframework.aop.framework.AopProxyUtils;
import org.springframework.aop.support.AopUtils;

/** Spring AOP のプロキシが横取りできるメソッドを探す。 */
public final class ProxiedMethods {

    private ProxiedMethods() {
    }

    /**
     * プロキシを通して呼び出せるメソッドを返す。private や final のように、プロキシで横取りできないメソッドなら null。
     *
     * @param method 呼び出したいメソッド
     * @param proxy Spring AOP のプロキシ
     * @return JDK プロキシなら、インタフェースのメソッド。CGLIB のプロキシなら、渡されたメソッド
     */
    public static @Nullable Method find(Method method, Object proxy) {
        return AopUtils.isJdkDynamicProxy(proxy) ? findInterfaceMethod(method, proxy)
                : isOverridden(method, proxy.getClass()) ? method : null;
    }

    /**
     * CGLIB のプロキシのクラスは、横取りできるメソッドをすべてオーバーライドしている。総称型の親のメソッドは、引数型が異なることが
     * あるため、実装クラスでのメソッドにそろえて比べる。実装が final でも、引数型の違う bridge を横取りできることがあるので、元の
     * メソッドでも比べる。
     */
    private static boolean isOverridden(Method method, Class<?> proxyClass) {
        Method specific = MethodSelection.specific(method, proxyClass);
        return MethodSelection.isVisible(specific, proxyClass) && Stream.of(proxyClass.getDeclaredMethods())
                .anyMatch(each -> isSameSignature(each, specific) || isSameSignature(each, method));
    }

    private static boolean isSameSignature(Method a, Method b) {
        return a.getName().equals(b.getName()) && MethodSelection.hasSameParameterTypes(a, b);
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
}
