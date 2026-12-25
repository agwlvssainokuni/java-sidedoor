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
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Stream;

import org.springframework.core.BridgeMethodResolver;
import org.springframework.core.MethodClassKey;
import org.springframework.core.ResolvableType;
import org.springframework.util.ClassUtils;
import org.springframework.util.ConcurrentReferenceHashMap;

/** 呼び出したときに、クラスで実際に動くメソッド。 */
public final class MethodSelection {

    /** 横取りのたびに、スタブの数だけ調べるので、残しておく。 */
    private static final Map<MethodClassKey, Method> SPECIFIC = new ConcurrentReferenceHashMap<>();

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
        return SPECIFIC.computeIfAbsent(new MethodClassKey(method, userClass), key -> select(method, userClass));
    }

    private static Method select(Method method, Class<?> type) {
        Method selected = overriding(method, type);
        if (Modifier.isPublic(selected.getModifiers())) {
            selected = ClassUtils.getMostSpecificMethod(selected, type);
        }
        if (!selected.isBridge()) {
            return selected;
        }
        Method target = bridged(selected);
        // 同じクラスのメソッドを呼ぶ bridge なら、サブクラスがオーバーライドしたものが動く。親のメソッドを呼ぶ bridge は、
        // super の呼出しと同じで、ほかのものは動かない。
        return target.getDeclaringClass() == selected.getDeclaringClass() && !hasSameParameterTypes(target, selected)
                ? select(target, type) : target;
    }

    /**
     * public でないメソッドを、親からサブクラスの順にたどり、最も近いオーバーライドを返す。途中で公開されていれば、別のパッケージの
     * クラスにも及ぶ。
     */
    private static Method overriding(Method method, Class<?> type) {
        int modifiers = method.getModifiers();
        if (Modifier.isPublic(modifiers) || Modifier.isPrivate(modifiers) || Modifier.isStatic(modifiers)) {
            return method;
        }
        List<Class<?>> subclasses = new ArrayList<>();
        for (Class<?> c = type; c != null && c != method.getDeclaringClass(); c = c.getSuperclass()) {
            subclasses.add(c);
        }
        Method current = method;
        for (Class<?> subclass : subclasses.reversed()) {
            if (isVisible(current, subclass)) {
                current = Stream.of(subclass.getDeclaredMethods())
                        .filter(each -> each.getName().equals(method.getName()) && hasSameParameterTypes(each, method)
                                && isOverridable(each))
                        .min(Comparator.comparing(Method::isBridge)).orElse(current);
            }
        }
        return current;
    }

    /** bridge の呼び先を返す。分からなければ、bridge そのものを返す。 */
    static Method bridged(Method bridge) {
        return findBridged(bridge).orElseGet(() -> {
            try {
                return BridgeMethodResolver.findBridgedMethod(bridge);
            } catch (LinkageError | TypeNotPresentException | MalformedParameterizedTypeException e) {
                return bridge;
            }
        });
    }

    /** bridge がオーバーライドするメソッドと、bridge を宣言したクラスでの引数型が同じもののうち、最も近いもの。 */
    private static Optional<Method> findBridged(Method bridge) {
        Class<?> type = bridge.getDeclaringClass();
        // 1つのクラスに複数あれば、本体があるもの、次に、bridge と引数型が同じものを優先する。
        Comparator<Method> order = Comparator.comparing((Method each) -> Modifier.isAbstract(each.getModifiers()))
                .thenComparing(each -> !hasSameParameterTypes(each, bridge));
        List<Method> members = TypeHierarchy.of(type).stream()
                .flatMap(each -> Stream.of(each.getDeclaredMethods())
                        .filter(method -> !method.isBridge() && !method.isSynthetic()
                                && method.getName().equals(bridge.getName())
                                && method.getParameterCount() == bridge.getParameterCount()
                                && isOverridable(method) && isVisible(method, type))
                        .sorted(order))
                .toList();
        try {
            return members.stream().filter(each -> hasSameParameterTypes(each, bridge)).findFirst()
                    .flatMap(overridden -> {
                        List<Class<?>> parameterTypes = resolveParameterTypes(overridden, type);
                        return members.stream()
                                .filter(each -> hasOverridingTypeParameters(each, overridden)
                                        && resolveParameterTypes(each, type).equals(parameterTypes))
                                .findFirst();
                    })
                    .filter(each -> each.getReturnType() != bridge.getReturnType()
                            || !hasSameParameterTypes(each, bridge) || isExposing(bridge, each));
        } catch (LinkageError | TypeNotPresentException | MalformedParameterizedTypeException e) {
            return Optional.empty();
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

    /** 型引数の数が、オーバーライドできる組合せか。型引数を持つメソッドは、持たないメソッドをオーバーライドしない。 */
    static boolean hasOverridingTypeParameters(Method overriding, Method overridden) {
        int count = overriding.getTypeParameters().length;
        return count == 0 || count == overridden.getTypeParameters().length;
    }

    /** 引数型を、指定されたクラスで型変数を解決した型にしたもの。解決できない引数は、消去した型のままとする。 */
    public static List<Class<?>> resolvedParameterTypes(Method method, Class<?> type) {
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

    private static boolean isOverridable(Method method) {
        return !Modifier.isPrivate(method.getModifiers()) && !Modifier.isStatic(method.getModifiers());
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
