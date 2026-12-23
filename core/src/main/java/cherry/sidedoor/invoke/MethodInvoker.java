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

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.stream.Stream;

import org.jspecify.annotations.Nullable;
import org.springframework.aop.framework.AopProxyUtils;
import org.springframework.core.MethodParameter;
import org.springframework.core.ResolvableType;
import org.springframework.util.ObjectUtils;

import cherry.sidedoor.ErrorCode;
import cherry.sidedoor.SidedoorException;
import cherry.sidedoor.resolve.BeanResolver;
import cherry.sidedoor.resolve.ClassResolver;
import cherry.sidedoor.resolve.MethodNotation;
import cherry.sidedoor.resolve.MethodResolver;
import cherry.sidedoor.script.ScriptEvaluator;
import cherry.sidedoor.script.ScriptException;
import cherry.sidedoor.script.ScriptResult;
import cherry.sidedoor.script.ValueConversionException;
import cherry.sidedoor.script.ValueConverter;

/** 名前で指定されたメソッドを、スクリプトで作った引数で呼び出す。 */
public class MethodInvoker {

    private final ClassResolver classResolver;

    private final BeanResolver beanResolver;

    private final ScriptEvaluator scriptEvaluator;

    private final ValueConverter valueConverter;

    public MethodInvoker(ClassResolver classResolver, BeanResolver beanResolver, ScriptEvaluator scriptEvaluator,
            ValueConverter valueConverter) {
        this.classResolver = classResolver;
        this.beanResolver = beanResolver;
        this.scriptEvaluator = scriptEvaluator;
        this.valueConverter = valueConverter;
    }

    /**
     * メソッドを呼び出す。
     *
     * @param method メソッドの指定
     * @param beanName Bean 名。null または空白なら、型だけで決める
     * @param script 引数を作るスクリプト。null または空白なら、引数なし
     * @throws SidedoorException 呼び出せないとき。呼び出したメソッドが投げた例外は、結果として返す
     */
    public InvocationResult invoke(String className, String method, @Nullable String beanName,
            @Nullable String script) {
        Class<?> type = classResolver.resolve(className);
        Method resolved = MethodResolver.resolve(type, method);
        Object bean = Modifier.isStatic(resolved.getModifiers()) ? null : beanResolver.resolve(type, beanName);
        @Nullable Object[] args = convert(evaluate(script), resolved, containingClass(resolved, type, bean));

        String notation = MethodNotation.canonical(resolved);
        InvocationTarget target = InvocationTarget.select(resolved, bean);
        try {
            target.method().trySetAccessible();
            return new InvocationResult(type.getName(), notation, target.method().invoke(target.object(), args), null);
        } catch (InvocationTargetException e) {
            return new InvocationResult(type.getName(), notation, null, e.getTargetException());
        } catch (LinkageError e) {
            // 静的メソッドの呼出しでクラスの初期化に失敗したとき。InvocationTargetException には包まれず、2回目からは
            // NoClassDefFoundError になる。
            return new InvocationResult(type.getName(), notation, null, e);
        } catch (IllegalAccessException e) {
            throw new IllegalStateException("メソッドにアクセスできません: %s#%s".formatted(type.getName(), notation), e);
        }
    }

    /** スクリプトを評価し、引数の並びにする。 */
    private List<@Nullable Object> evaluate(@Nullable String script) {
        if (script == null || script.isBlank()) {
            return List.of();
        }
        try {
            return toArguments(scriptEvaluator.evaluate(script));
        } catch (ScriptException e) {
            throw new SidedoorException(ErrorCode.SCRIPT_ERROR, String.valueOf(e.getMessage()), e.getCause());
        }
    }

    private static List<@Nullable Object> toArguments(ScriptResult result) {
        if (result.undefined()) {
            return List.of();
        }
        Object value = result.value();
        if (value instanceof List<?> list) {
            return Collections.unmodifiableList(list);
        }
        if (value != null && value.getClass().isArray()) {
            return Arrays.asList(ObjectUtils.toObjectArray(value));
        }
        return Collections.singletonList(value);
    }

    /**
     * メソッドを宣言した型の型変数を解決できるクラス。Bean の実際のクラスを使うが、Spring Data のリポジトリのように、
     * プロキシのインタフェースでだけ決まることもある。
     */
    @SuppressWarnings("ReferenceEquality") // ResolvableType.NONE は同一性で調べる定数
    private static Class<?> containingClass(Method method, Class<?> type, @Nullable Object bean) {
        if (bean == null) {
            return type;
        }
        return Stream.of(AopProxyUtils.ultimateTargetClass(bean), bean.getClass()).filter(each -> {
            ResolvableType declaring = ResolvableType.forClass(each).as(method.getDeclaringClass());
            return declaring != ResolvableType.NONE && !declaring.hasUnresolvableGenerics();
        }).findFirst().orElse(type);
    }

    private @Nullable Object[] convert(List<@Nullable Object> values, Method method, Class<?> containingClass) {
        int count = method.getParameterCount();
        if (values.size() != count) {
            throw new SidedoorException(ErrorCode.ARGUMENT_MISMATCH, "引数の数が違います: %s の引数は %d 個ですが、スクリプトの値は %d 個です"
                    .formatted(MethodNotation.canonical(method), count, values.size()));
        }
        @Nullable Object[] args = new Object[count];
        for (int i = 0; i < count; i++) {
            try {
                args[i] = valueConverter.convert(values.get(i),
                        new MethodParameter(method, i).withContainingClass(containingClass));
            } catch (ValueConversionException e) {
                throw new SidedoorException(ErrorCode.ARGUMENT_MISMATCH, "%d 番目の引数: %s".formatted(i + 1, e.getMessage()),
                        e.getCause());
            }
        }
        return args;
    }
}
