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
import java.lang.reflect.Modifier;
import java.lang.reflect.Proxy;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.stream.Stream;

import org.aopalliance.intercept.MethodInterceptor;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.aop.SpringProxy;
import org.springframework.aop.TargetSource;
import org.springframework.aop.aspectj.AspectJPrecedenceInformation;
import org.springframework.aop.framework.Advised;
import org.springframework.aop.framework.DefaultAdvisorChainFactory;
import org.springframework.beans.factory.config.ConfigurableListableBeanFactory;
import org.springframework.core.annotation.MergedAnnotations;
import org.springframework.core.annotation.MergedAnnotations.SearchStrategy;

import cherry.sidedoor.resolve.BeanCandidate;
import cherry.sidedoor.resolve.BeanResolver;
import cherry.sidedoor.resolve.MethodSelection;
import cherry.sidedoor.resolve.ProxiedMethods;

/**
 * スタブが確実に効かないメソッドを見分ける。
 *
 * <p>効くかどうかは、動かさなければ分からない。同じ Bean の中からの呼出しには効かないし、Bean を作らなければ調べられないことも
 * ある。どの Bean でも、スタブを動かすアスペクトを通らないと分かるときだけ、理由を返す。
 */
public final class StubReach {

    private static final Logger LOG = LoggerFactory.getLogger(StubReach.class);

    private static final String CALLER = "このメソッドを呼んでいる Bean のメソッドに登録してください";

    private static final String ASPECT = "org.aspectj.lang.annotation.Aspect";

    /** AspectJ で織り込まれたクラスに加えられる項目の名前の、始めの部分。 */
    private static final String WOVEN = "ajc$";

    private final ConfigurableListableBeanFactory beanFactory;

    private final BeanResolver beanResolver;

    public StubReach(ConfigurableListableBeanFactory beanFactory, BeanResolver beanResolver) {
        this.beanFactory = beanFactory;
        this.beanResolver = beanResolver;
    }

    /**
     * スタブが効かない理由を返す。
     *
     * @param type スタブを登録するクラス
     * @return 効くか、分からなければ null
     */
    @Nullable String ineffective(Class<?> type, Method method) {
        try {
            return find(type, method);
        } catch (Exception | LinkageError e) {
            LOG.debug("スタブが効くかを調べられません: {}", method, e);
            return null;
        }
    }

    private @Nullable String find(Class<?> type, Method method) throws Exception {
        if (isWoven(type) || isWoven(method.getDeclaringClass())) {
            return null;
        }
        if (Modifier.isStatic(method.getModifiers())) {
            return "static のメソッドには効きません。" + CALLER;
        }
        List<BeanCandidate> beans = beanResolver.candidates(type);
        if (beans.isEmpty()) {
            return beanFactory.getParentBeanFactory() != null ? null
                    : "このクラスの Bean が見つかりません。スタブは、Bean のメソッドにだけ効きます";
        }
        Set<String> aspects = aspects();
        String reason = null;
        for (BeanCandidate bean : beans) {
            // 作られていない Bean は、調べるために作ることはしない。
            if (!beanFactory.containsSingleton(bean.beanName()) || !beanFactory.isSingleton(bean.beanName())) {
                return null;
            }
            reason = find(beanFactory.getBean(bean.beanName()), method, aspects);
            if (reason == null) {
                return null;
            }
        }
        return reason;
    }

    /** Bean がプロキシなら、内側のプロキシまで順に調べる。 */
    private static @Nullable String find(Object bean, Method method, Set<String> aspects) throws Exception {
        Object current = bean;
        boolean bypassed = false;
        while (current instanceof Advised advised) {
            TargetSource source = advised.getTargetSource();
            if (!source.isStatic()) {
                return null;
            }
            Object target = source.getTarget();
            Method proxied = ProxiedMethods.find(method, current);
            if (proxied == null) {
                bypassed = true;
            } else if (DefaultAdvisorChainFactory.INSTANCE
                    .getInterceptorsAndDynamicInterceptionAdvice(advised, proxied, target == null ? null : target.getClass())
                    .stream().anyMatch(advice -> mayRunStubs(advice, aspects))) {
                return null;
            }
            if (target == null) {
                break;
            }
            current = target;
        }
        // 中を見せないプロキシ({@code opaque})か、織り込まれたクラス。
        if (current instanceof SpringProxy || isWoven(current.getClass())) {
            return null;
        }
        return reason(current.getClass(), method, bypassed);
    }

    /** @param bypassed メソッドが、プロキシを通らないか */
    private static String reason(Class<?> targetClass, Method method, boolean bypassed) {
        // JDK プロキシやラムダ式のクラスは final だが、さらにプロキシにできる。
        if (!Proxy.isProxyClass(targetClass) && !targetClass.isHidden()) {
            int modifiers = MethodSelection.specific(method, targetClass).getModifiers();
            if (Modifier.isPrivate(modifiers) || Modifier.isFinal(modifiers)) {
                return "%s のメソッドには効きません。%s".formatted(Modifier.isPrivate(modifiers) ? "private" : "final", CALLER);
            }
            if (Modifier.isFinal(targetClass.getModifiers())) {
                return "final のクラスには効きません。" + CALLER;
            }
        }
        return bypassed ? "Bean のプロキシを通らないメソッド(公開していないか、インタフェースにない)には効きません。" + CALLER
                : "アスペクトの範囲に入っていません。スタブを動かすアスペクトがあるかと、そのポイントカットを確かめてください";
    }

    /**
     * スタブを動かすアドバイスかもしれないか。
     *
     * @param aspects スタブを動かすアスペクトの Bean 名。分からなければ空
     */
    private static boolean mayRunStubs(Object advice, Set<String> aspects) {
        if (!(advice instanceof MethodInterceptor)) {
            // 引数などを見て、呼び出したときに決まるもの。
            return true;
        }
        if (aspects.isEmpty()) {
            return advice instanceof AspectJPrecedenceInformation
                    || !advice.getClass().getName().startsWith("org.springframework.");
        }
        return advice instanceof AspectJPrecedenceInformation aspect && aspects.contains(aspect.getAspectName());
    }

    /** {@link StubInterception} を、直接か間接に注入されたアスペクトの Bean 名。 */
    private Set<String> aspects() {
        Deque<String> pending = new ArrayDeque<>(
                List.of(beanFactory.getBeanNamesForType(StubInterception.class, true, false)));
        Set<String> dependents = new HashSet<>();
        while (!pending.isEmpty()) {
            Stream.of(beanFactory.getDependentBeans(pending.pop())).filter(dependents::add).forEach(pending::add);
        }
        dependents.removeIf(name -> !isAspect(name));
        return dependents;
    }

    /** AspectJ がクラスパスにないこともあるので、アノテーションを名前で調べる。 */
    private boolean isAspect(String beanName) {
        Class<?> type = beanFactory.containsBean(beanName) ? beanFactory.getType(beanName, false) : null;
        return type != null && MergedAnnotations.from(type, SearchStrategy.TYPE_HIERARCHY).isPresent(ASPECT);
    }

    private static boolean isWoven(Class<?> type) {
        for (Class<?> each = type; each != null && each != Object.class; each = each.getSuperclass()) {
            if (Stream.of(each.getDeclaredFields()).anyMatch(field -> field.getName().startsWith(WOVEN))) {
                return true;
            }
        }
        return false;
    }
}
