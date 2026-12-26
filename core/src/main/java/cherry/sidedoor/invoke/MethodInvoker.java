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
import java.time.Duration;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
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

    /** 終わらない処理を呼び出しても、いつかは結果を返せるようにする。 */
    private static final Duration TIMEOUT = Duration.ofSeconds(60);

    private final ClassResolver classResolver;

    private final BeanResolver beanResolver;

    private final ScriptEvaluator scriptEvaluator;

    private final ValueConverter valueConverter;

    private final Duration timeout;

    public MethodInvoker(ClassResolver classResolver, BeanResolver beanResolver, ScriptEvaluator scriptEvaluator,
            ValueConverter valueConverter) {
        this(classResolver, beanResolver, scriptEvaluator, valueConverter, TIMEOUT);
    }

    /** @param timeout 非同期のメソッドが終わるのを待つ上限 */
    MethodInvoker(ClassResolver classResolver, BeanResolver beanResolver, ScriptEvaluator scriptEvaluator,
            ValueConverter valueConverter, Duration timeout) {
        this.classResolver = classResolver;
        this.beanResolver = beanResolver;
        this.scriptEvaluator = scriptEvaluator;
        this.valueConverter = valueConverter;
        this.timeout = timeout;
    }

    /**
     * メソッドを呼び出す。非同期のメソッドなら、終わるのを待ち、その値か例外を結果とする。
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
        Object returned;
        try {
            target.method().trySetAccessible();
            returned = target.method().invoke(target.object(), args);
        } catch (InvocationTargetException e) {
            return new InvocationResult(type.getName(), notation, null, e.getTargetException());
        } catch (LinkageError e) {
            // 静的メソッドの呼出しでクラスの初期化に失敗したとき。InvocationTargetException には包まれず、2回目からは
            // NoClassDefFoundError になる。
            return new InvocationResult(type.getName(), notation, null, e);
        } catch (IllegalAccessException e) {
            throw new IllegalStateException("メソッドにアクセスできません: %s#%s".formatted(type.getName(), notation), e);
        }
        Future<?> future = toFuture(returned);
        return future == null ? new InvocationResult(type.getName(), notation, returned, null)
                : await(type.getName(), notation, future);
    }

    /** 非同期のメソッドの戻り値なら、終わるのを待てるものにする。そうでなければ null。 */
    private static @Nullable Future<?> toFuture(@Nullable Object returned) {
        if (returned instanceof CompletionStage<?> stage) {
            // get や toCompletableFuture を使えないものもあるので、終わったことを知らせてもらう。
            CompletableFuture<@Nullable Object> future = new CompletableFuture<>();
            stage.whenComplete((value, thrown) -> {
                if (thrown == null) {
                    future.complete(value);
                } else {
                    future.completeExceptionally(thrown);
                }
            });
            return future;
        }
        return returned instanceof Future<?> future ? future : null;
    }

    /** 非同期のメソッドが終わるのを待つ。待たずに返すと、後で失敗しても、成功したように見える。 */
    private InvocationResult await(String className, String notation, Future<?> future) {
        Throwable thrown;
        try {
            return new InvocationResult(className, notation, future.get(timeout.toNanos(), TimeUnit.NANOSECONDS), null);
        } catch (ExecutionException e) {
            thrown = original(e);
        } catch (TimeoutException e) {
            thrown = new TimeoutException("%d秒待っても終わりませんでした".formatted(timeout.toSeconds()));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            thrown = e;
        } catch (RuntimeException e) {
            // 取り消されたとき(CancellationException)など。
            thrown = e;
        }
        return new InvocationResult(className, notation, null, thrown);
    }

    /** 非同期の処理の仕組みが包んだ例外から、もとの例外を取り出す。 */
    private static Throwable original(ExecutionException e) {
        Throwable original = e;
        while (original instanceof ExecutionException || original instanceof CompletionException) {
            Throwable cause = original.getCause();
            if (cause == null) {
                break;
            }
            original = cause;
        }
        return original;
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
