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
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;

import org.aopalliance.intercept.MethodInterceptor;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.aop.SpringProxy;
import org.springframework.aop.TargetSource;
import org.springframework.aop.aspectj.AspectJPrecedenceInformation;
import org.springframework.aop.config.AopConfigUtils;
import org.springframework.aop.framework.Advised;
import org.springframework.aop.framework.DefaultAdvisorChainFactory;
import org.springframework.aop.framework.ProxyConfig;
import org.springframework.beans.factory.config.ConfigurableListableBeanFactory;
import org.springframework.util.ClassUtils;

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

    private static final String OUT_OF_RANGE = "アスペクトの範囲に入っていません。スタブを動かすアスペクトがあるかと、そのポイントカットを確かめてください";

    /** 入力検証の {@code ConstraintValidator} なども当たる。クラスだけからは、エンティティなどと見分けられない。 */
    private static final String NO_BEAN = "このクラスの Bean が見つかりません。スタブは、Spring が作ったオブジェクトにだけ効きます。"
            + "JPA の AttributeConverter のように、フレームワークが Spring に作らせるものには、効くことがあります";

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
            return mayExist(type) ? null : NO_BEAN;
        }
        List<String> reasons = new ArrayList<>();
        for (BeanCandidate bean : beans) {
            String reason = isCreated(bean.beanName()) ? find(beanFactory.getBean(bean.beanName()), method) : null;
            if (reason == null) {
                return null;
            }
            reasons.add(reason);
        }
        // 範囲に加えれば効く Bean があれば、そのことを知らせる。
        return reasons.contains(OUT_OF_RANGE) ? OUT_OF_RANGE : reasons.getFirst();
    }

    /**
     * Bean がすでに作られているか。調べるために作ることはしない。{@code FactoryBean} の作るものは、ほかの Bean に注入されていれば、
     * 作られている。
     */
    private boolean isCreated(String beanName) {
        return beanFactory.containsSingleton(beanName) && beanFactory.isSingleton(beanName)
                && (!beanFactory.isFactoryBean(beanName) || beanFactory.getDependentBeans(beanName).length > 0);
    }

    /** 候補になくても、Bean があるかもしれないか。作られるまで、宣言の型(インタフェースなど)しか分からない Bean がある。 */
    private boolean mayExist(Class<?> type) {
        return beanFactory.getParentBeanFactory() != null
                || Stream.of(beanFactory.getBeanDefinitionNames()).filter(name -> !isCreated(name)).anyMatch(name -> {
                    Class<?> declared = beanFactory.getType(name, false);
                    return declared == null || declared.isAssignableFrom(type);
                });
    }

    /** Bean がプロキシなら、内側のプロキシまで順に調べる。 */
    private @Nullable String find(Object bean, Method method) throws Exception {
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
                    .stream().anyMatch(StubReach::mayRunStubs)) {
                return null;
            }
            if (target == null) {
                // 宣言的な HTTP クライアントのように、実体のないプロキシ。
                return reason(current.getClass(), method, bypassed);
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
    private String reason(Class<?> targetClass, Method method, boolean bypassed) {
        // JDK プロキシやラムダ式のクラスは final だが、さらにプロキシにできる。
        if (!Proxy.isProxyClass(targetClass) && !targetClass.isHidden()) {
            Method specific = MethodSelection.specific(method, targetClass);
            int modifiers = specific.getModifiers();
            boolean isFinal = !isProxiedByInterface(specific, targetClass)
                    && (Modifier.isFinal(modifiers) || Modifier.isFinal(targetClass.getModifiers()));
            if (Modifier.isPrivate(modifiers) || isFinal) {
                return "%sには効きません。%s".formatted(Modifier.isPrivate(modifiers) ? "private のメソッド"
                        : Modifier.isFinal(modifiers) ? "final のメソッド" : "final のクラス", CALLER);
            }
        }
        return bypassed ? "Bean のプロキシを通らないメソッド(公開していないか、インタフェースにない)には効きません。" + CALLER
                : OUT_OF_RANGE;
    }

    /** アスペクトの範囲に加えれば、インタフェースの JDK プロキシで横取りできるメソッドか。final でもよい。 */
    private boolean isProxiedByInterface(Method method, Class<?> targetClass) {
        return beanFactory.containsSingleton(AopConfigUtils.AUTO_PROXY_CREATOR_BEAN_NAME)
                && beanFactory.getBean(AopConfigUtils.AUTO_PROXY_CREATOR_BEAN_NAME) instanceof ProxyConfig config
                && !config.isProxyTargetClass()
                && ClassUtils.getInterfaceMethodIfPossible(method, targetClass).getDeclaringClass().isInterface();
    }

    /**
     * スタブを動かすアドバイスかもしれないか。どのアスペクトがスタブを動かすのかは、注入の仕方などによって分からないことがあるので、
     * 結果を差し替えられるアスペクトは、すべて当てはまるものとする。
     */
    private static boolean mayRunStubs(Object advice) {
        if (!(advice instanceof MethodInterceptor)) {
            // 引数などを見て、呼び出したときに決まるもの。
            return true;
        }
        return advice instanceof AspectJPrecedenceInformation aspect ? !aspect.isAfterAdvice()
                : !advice.getClass().getName().startsWith("org.springframework.");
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
