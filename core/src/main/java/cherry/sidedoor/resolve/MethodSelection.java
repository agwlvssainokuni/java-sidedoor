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

import java.lang.reflect.MalformedParameterizedTypeException;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

import org.jspecify.annotations.Nullable;
import org.springframework.core.BridgeMethodResolver;
import org.springframework.core.MethodClassKey;
import org.springframework.core.ResolvableType;
import org.springframework.util.ClassUtils;
import org.springframework.util.ConcurrentReferenceHashMap;

/** 呼び出したときに、クラスで実際に動くメソッド。 */
public final class MethodSelection {

    /** 調べるのに時間がかかるので、残しておく。 */
    private static final Map<MethodClassKey, Method> BRIDGED = new ConcurrentReferenceHashMap<>();

    private MethodSelection() {
    }

    /**
     * 呼び出したときに、クラスで実際に動くメソッドを返す。bridge なら、その呼び先とする。
     *
     * <p>Spring の {@code AopUtils.getMostSpecificMethod} は、bridge の呼び先を探すときに {@code int} と {@code Integer} の
     * ような型を区別しないため、引数がそれだけ違う別のメソッドを返すことがある。
     *
     * @return クラスがメソッドを継承も実装もしていなければ、渡されたメソッド
     */
    public static Method specific(Method method, Class<?> targetClass) {
        Class<?> userClass = ClassUtils.getUserClass(targetClass);
        Class<?> declaring = method.getDeclaringClass();
        if (!ClassUtils.getUserClass(declaring).isAssignableFrom(userClass) && !Proxy.isProxyClass(declaring)) {
            return method;
        }
        Method specific = ClassUtils.getMostSpecificMethod(method, userClass);
        return specific.isBridge() ? bridged(specific, userClass) : specific;
    }

    /** 指定されたクラスでの、bridge の呼び先を返す。 */
    static Method bridged(Method bridge, Class<?> type) {
        return BRIDGED.computeIfAbsent(new MethodClassKey(bridge, type), key -> {
            Method bridged = findBridged(bridge, type);
            return bridged != null ? bridged : BridgeMethodResolver.getMostSpecificMethod(bridge, type);
        });
    }

    /** bridge がオーバーライドするメソッドと、指定されたクラスでの引数型が同じもののうち、最も近いもの。 */
    private static @Nullable Method findBridged(Method bridge, Class<?> type) {
        List<Method> members = TypeHierarchy.of(type).stream()
                .flatMap(each -> Stream.of(each.getDeclaredMethods()))
                .filter(each -> !each.isBridge() && !each.isSynthetic() && each.getName().equals(bridge.getName())
                        && each.getParameterCount() == bridge.getParameterCount()
                        && !Modifier.isStatic(each.getModifiers()) && isVisible(each, type))
                .toList();
        List<Class<?>> parameterTypes = List.of(bridge.getParameterTypes());
        try {
            return members.stream().filter(each -> List.of(each.getParameterTypes()).equals(parameterTypes)).findFirst()
                    .map(overridden -> resolveParameterTypes(overridden, type))
                    .flatMap(actual -> members.stream()
                            .filter(each -> resolveParameterTypes(each, type).equals(actual)).findFirst())
                    .filter(each -> each.getReturnType() != bridge.getReturnType()
                            || !hasSameParameterTypes(each, bridge) || isExposing(bridge, each))
                    .orElse(null);
        } catch (LinkageError | TypeNotPresentException | MalformedParameterizedTypeException e) {
            return null;
        }
    }

    /**
     * 引数型も戻り値の型も同じメソッドを呼ぶための bridge か。Java では、public でないクラスのメソッドを、public なクラスで公開する
     * ときにだけできる。ほかは、Kotlin などのコンパイラが、オーバーライドした別のメソッドを呼ぶために作ったものである。
     */
    private static boolean isExposing(Method bridge, Method method) {
        return Modifier.isPublic(bridge.getDeclaringClass().getModifiers())
                && !Modifier.isPublic(method.getDeclaringClass().getModifiers())
                && !Modifier.isAbstract(method.getModifiers());
    }

    static boolean hasSameParameterTypes(Method a, Method b) {
        return Arrays.equals(a.getParameterTypes(), b.getParameterTypes());
    }

    /** 引数型を、指定されたクラスで型変数を解決した型にしたもの。解決できない引数は、消去した型のままとする。 */
    static List<Class<?>> resolvedParameterTypes(Method method, Class<?> type) {
        try {
            return resolveParameterTypes(method, type);
        } catch (LinkageError | TypeNotPresentException | MalformedParameterizedTypeException e) {
            // 型引数のクラスがクラスパスにないときなど。
            return List.of(method.getParameterTypes());
        }
    }

    private static List<Class<?>> resolveParameterTypes(Method method, Class<?> type) {
        Class<?>[] erased = method.getParameterTypes();
        List<Class<?>> resolved = new ArrayList<>();
        for (int i = 0; i < erased.length; i++) {
            Class<?> resolvedType = ResolvableType.forMethodParameter(method, i, type).resolve();
            resolved.add(resolvedType == null ? erased[i] : resolvedType);
        }
        return resolved;
    }

    /** クラスで宣言しているか、継承して見えるメソッドか。別のパッケージの、公開していないメソッドは見えない。 */
    public static boolean isVisible(Method method, Class<?> type) {
        int modifiers = method.getModifiers();
        return Modifier.isPublic(modifiers) || Modifier.isProtected(modifiers) || method.getDeclaringClass() == type
                || (!Modifier.isPrivate(modifiers) && isSamePackage(method, type));
    }

    static boolean isSamePackage(Method method, Class<?> type) {
        return method.getDeclaringClass().getPackageName().equals(type.getPackageName());
    }
}
