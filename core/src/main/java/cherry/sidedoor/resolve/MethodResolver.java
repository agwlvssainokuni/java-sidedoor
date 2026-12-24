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
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.IntStream;

import org.jspecify.annotations.Nullable;
import org.springframework.core.ResolvableType;

import cherry.sidedoor.ErrorCode;
import cherry.sidedoor.SidedoorException;

/** メソッドの候補を挙げ、{@code name}、{@code name(T1,T2)} の指定から1つに決める。 */
public final class MethodResolver {

    private static final String IDENTIFIER = "\\p{javaJavaIdentifierStart}\\p{javaJavaIdentifierPart}*";

    private static final String TYPE = IDENTIFIER + "(?:\\." + IDENTIFIER + ")*(?:\\[\\])*";

    private static final Pattern SPECIFICATION = Pattern.compile(
            "(?<name>" + IDENTIFIER + ")(?<list>\\((?<types>" + TYPE + "(?:," + TYPE + ")*)?\\))?");

    /** 同じメソッドかどうかの判定に使う、名前と引数型の組。 */
    private record Signature(String name, List<Class<?>> parameterTypes) {
    }

    private MethodResolver() {
    }

    /**
     * 指定できるメソッドを、正規の表記の順に返す。
     *
     * <p>クラスで宣言したメソッドと、継承した private 以外のメソッドからなる。{@code Object} のメソッド、オーバーライドされた
     * もの、コンパイラが生成したものは含まない。同じ表記になるものは1つにする。
     */
    public static List<Method> candidates(Class<?> type) {
        Map<Signature, Method> candidates = new HashMap<>();
        Map<Signature, List<Method>> nearer = new HashMap<>();
        for (Class<?> declaring : TypeHierarchy.of(type)) {
            if (declaring == Object.class) {
                continue;
            }
            List<Method> declared = new ArrayList<>();
            for (Method method : declaring.getDeclaredMethods()) {
                if (declaring != type && !isInherited(method)) {
                    continue;
                }
                if (method.isBridge()) {
                    // 呼び先と引数型が同じ bridge は、public でないクラスのメソッドの公開か、戻り値の型の違いを埋めるもの。
                    if (!hasSameParameterTypes(method, MethodSelection.bridged(method, declaring))) {
                        declared.add(method);
                    }
                    continue;
                }
                if (method.isSynthetic()) {
                    continue;
                }
                declared.add(method);
                if (!isOverridden(method, type, nearer)) {
                    // オーバーライドの関係がないのに同じ表記になるのは、別のパッケージの、公開していないメソッドがあるとき。
                    // Java のコードから見えるほうを優先する。
                    candidates.merge(erasedSignature(method), method,
                            (near, far) -> Modifier.isPublic(far.getModifiers()) ? far : near);
                }
            }
            declared.forEach(method -> nearer.computeIfAbsent(erasedSignature(method), key -> new ArrayList<>())
                    .add(method));
        }
        return candidates.values().stream().sorted(Comparator.comparing(MethodNotation::canonical)).toList();
    }

    private static boolean isOverridden(Method method, Class<?> type, Map<Signature, List<Method>> nearer) {
        // bridge が生成されない場合に備えて、実際の型でも調べる。bridge と実際の型が同じメソッドは、その呼び先である。
        return nearer.getOrDefault(erasedSignature(method), List.of()).stream()
                .anyMatch(each -> overrides(each, method))
                || nearer.getOrDefault(resolvedSignature(method, type), List.of()).stream()
                        .anyMatch(each -> !each.isBridge() && overrides(each, method));
    }

    /** 引数型が同じ、より近い型のメソッドが、オーバーライドしている(静的メソッドなら、隠している)か。 */
    private static boolean overrides(Method nearer, Method method) {
        int modifiers = method.getModifiers();
        if (Modifier.isPublic(modifiers)) {
            return Modifier.isPublic(nearer.getModifiers());
        }
        return Modifier.isProtected(modifiers) || MethodSelection.isSamePackage(method, nearer.getDeclaringClass());
    }

    private static boolean hasSameParameterTypes(Method a, Method b) {
        return Arrays.equals(a.getParameterTypes(), b.getParameterTypes());
    }

    /** 指定に合うメソッドを1つに決める。 */
    public static Method resolve(Class<?> type, String specification) {
        String normalized = specification.replaceAll("[\\s\\u3000]+", "");
        Matcher matcher = SPECIFICATION.matcher(normalized);
        if (!matcher.matches()) {
            throw new SidedoorException(ErrorCode.INVALID_REQUEST, "メソッドの指定が正しくありません: " + specification);
        }
        String name = matcher.group("name");
        List<String> parameterTypes = matcher.group("list") == null ? null
                : matcher.group("types") == null ? List.of() : List.of(matcher.group("types").split(","));

        List<Method> candidates = candidates(type).stream().filter(method -> method.getName().equals(name)).toList();
        List<Method> erased = candidates.stream()
                .filter(method -> parameterTypes == null || matches(List.of(method.getParameterTypes()), parameterTypes))
                .toList();
        // 消去した型で1つも一致しないときだけ、指定されたクラスで解決した実際の型で照合する。
        List<Method> matched = parameterTypes == null || !erased.isEmpty() ? erased : candidates.stream()
                .filter(method -> matches(resolvedSignature(method, type).parameterTypes(), parameterTypes))
                .toList();
        if (matched.size() == 1) {
            return matched.getFirst();
        }
        if (matched.isEmpty()) {
            throw new SidedoorException(ErrorCode.METHOD_NOT_FOUND,
                    "メソッドが見つかりません: %s#%s".formatted(type.getName(), normalized));
        }
        // 単純名としても一致するものがほかにあっても、正規の表記どおりのものを優先する。
        return matched.stream().filter(method -> MethodNotation.canonical(method).equals(normalized)).findFirst()
                .orElseThrow(() -> new SidedoorException(ErrorCode.METHOD_AMBIGUOUS,
                        "該当するメソッドが複数あります: %s#%s".formatted(type.getName(), normalized),
                        matched.stream().map(MethodNotation::canonical).toList()));
    }

    private static boolean matches(List<Class<?>> types, List<String> names) {
        return types.size() == names.size() && IntStream.range(0, types.size())
                .allMatch(i -> matches(types.get(i), names.get(i)));
    }

    private static boolean matches(Class<?> type, String name) {
        @Nullable String canonicalName = type.getCanonicalName();
        return name.equals(type.getTypeName()) || name.equals(canonicalName) || name.equals(type.getSimpleName());
    }

    private static boolean isInherited(Method method) {
        int modifiers = method.getModifiers();
        return !Modifier.isPrivate(modifiers)
                && !(Modifier.isStatic(modifiers) && method.getDeclaringClass().isInterface());
    }

    private static Signature erasedSignature(Method method) {
        return new Signature(method.getName(), List.of(method.getParameterTypes()));
    }

    /** 総称型の引数を、指定されたクラスでの具体的な型にしたもの。 */
    private static Signature resolvedSignature(Method method, Class<?> type) {
        return new Signature(method.getName(), resolvedParameterTypes(method, type));
    }

    /** 引数型を、指定されたクラスで型変数を解決した型にしたもの。解決できない引数は消去した型のままとする。 */
    static List<Class<?>> resolvedParameterTypes(Method method, Class<?> type) {
        Class<?>[] erased = method.getParameterTypes();
        List<Class<?>> resolved = new ArrayList<>();
        for (int i = 0; i < erased.length; i++) {
            Class<?> resolvedType = ResolvableType.forMethodParameter(method, i, type).resolve();
            resolved.add(resolvedType == null ? erased[i] : resolvedType);
        }
        return resolved;
    }
}
