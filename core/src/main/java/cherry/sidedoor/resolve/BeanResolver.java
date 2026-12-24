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

import java.lang.reflect.Proxy;
import java.util.Collection;
import java.util.List;
import java.util.Objects;
import java.util.TreeSet;
import java.util.stream.Stream;

import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.aop.SpringProxy;
import org.springframework.aop.framework.Advised;
import org.springframework.aop.framework.AopProxyUtils;
import org.springframework.aop.framework.autoproxy.AutoProxyUtils;
import org.springframework.beans.factory.BeanNotOfRequiredTypeException;
import org.springframework.beans.factory.NoSuchBeanDefinitionException;
import org.springframework.beans.factory.NoUniqueBeanDefinitionException;
import org.springframework.beans.factory.config.BeanDefinition;
import org.springframework.beans.factory.config.ConfigurableListableBeanFactory;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.core.DecoratingProxy;
import org.springframework.util.ClassUtils;

import cherry.sidedoor.ErrorCode;
import cherry.sidedoor.SidedoorException;

/** 型と名前から Bean を決める。 */
public class BeanResolver {

    private static final Logger LOG = LoggerFactory.getLogger(BeanResolver.class);

    private static final List<Class<?>> PROXY_INTERFACES = List.of(SpringProxy.class, Advised.class,
            DecoratingProxy.class);

    private final ConfigurableApplicationContext applicationContext;

    public BeanResolver(ConfigurableApplicationContext applicationContext) {
        this.applicationContext = applicationContext;
    }

    /**
     * Bean を1つに決める。
     *
     * @param beanName Bean 名。null または空白なら、型だけで決める
     */
    public Object resolve(Class<?> type, @Nullable String beanName) {
        return beanName == null || beanName.isBlank() ? resolveByType(type) : resolveByName(type, beanName.strip());
    }

    private Object resolveByName(Class<?> type, String beanName) {
        if (!applicationContext.containsBean(beanName)) {
            throw new SidedoorException(ErrorCode.BEAN_NOT_FOUND, "Bean が見つかりません: " + beanName);
        }
        Object bean = applicationContext.getBean(beanName);
        if (!type.isInstance(bean) && !type.isAssignableFrom(AopProxyUtils.ultimateTargetClass(bean))) {
            throw new SidedoorException(ErrorCode.BEAN_NOT_FOUND,
                    "Bean %s の型は %s ではありません".formatted(beanName, type.getName()));
        }
        return bean;
    }

    private Object resolveByType(Class<?> type) {
        try {
            return applicationContext.getBean(type);
        } catch (NoUniqueBeanDefinitionException e) {
            // @Primary の Bean が複数あるときなど、例外が名前を持たないことがある。
            Collection<String> names = e.getBeanNamesFound();
            throw ambiguous(type, names != null ? names : candidateNames(type));
        } catch (NoSuchBeanDefinitionException | BeanNotOfRequiredTypeException e) {
            // JDK プロキシの Bean は実装クラスのインスタンスではないので、プロキシの内側のクラスで探し直す。
            return applicationContext.getBean(resolveNameByUserClass(type));
        }
    }

    private String resolveNameByUserClass(Class<?> type) {
        List<String> names = candidateNames(type);
        if (names.isEmpty()) {
            throw new SidedoorException(ErrorCode.BEAN_NOT_FOUND, "型に合う Bean が見つかりません: " + type.getName());
        }
        if (names.size() == 1) {
            return names.getFirst();
        }
        List<String> primaries = names.stream().filter(this::isPrimary).toList();
        if (primaries.size() != 1) {
            throw ambiguous(type, names);
        }
        return primaries.getFirst();
    }

    private List<String> candidateNames(Class<?> type) {
        return candidates(type).stream().map(BeanCandidate::beanName).toList();
    }

    private static SidedoorException ambiguous(Class<?> type, Collection<String> names) {
        return new SidedoorException(ErrorCode.BEAN_AMBIGUOUS, "型に合う Bean が複数あります: " + type.getName(),
                names.stream().sorted().toList());
    }

    /**
     * Bean の候補を、Bean 名の順に返す。Bean は初期化しない。
     *
     * @param type 絞り込む型。null ならすべて
     */
    public List<BeanCandidate> candidates(@Nullable Class<?> type) {
        ConfigurableListableBeanFactory beanFactory = applicationContext.getBeanFactory();
        TreeSet<String> names = new TreeSet<>(List.of(beanFactory.getBeanDefinitionNames()));
        names.addAll(List.of(beanFactory.getSingletonNames()));
        return names.stream().map(name -> candidate(name, type)).filter(Objects::nonNull).toList();
    }

    private @Nullable BeanCandidate candidate(String beanName, @Nullable Class<?> type) {
        try {
            BeanDefinition definition = definition(beanName);
            if (definition != null && definition.isAbstract()) {
                return null;
            }
            Class<?> beanType = applicationContext.getBeanFactory().getType(beanName, false);
            Class<?> userClass = userClass(beanName, beanType, definition);
            if (userClass == null) {
                return null;
            }
            boolean matched = type == null || type.isAssignableFrom(userClass)
                    || (beanType != null && type.isAssignableFrom(beanType));
            return matched ? new BeanCandidate(beanName, userClass.getName()) : null;
        } catch (RuntimeException | LinkageError e) {
            LOG.debug("Bean の型を調べられないため、候補から除きます: {}", beanName, e);
            return null;
        }
    }

    private @Nullable Class<?> userClass(String beanName, @Nullable Class<?> beanType,
            @Nullable BeanDefinition definition) {
        // 自動プロキシの対象になった Bean は、元のクラスが定義に記録されている。FactoryBean では、作られる Bean ではなく
        // FactoryBean 自身のクラスのことがあるので使わない。
        if (definition != null && !applicationContext.getBeanFactory().isFactoryBean(beanName)
                && definition.getAttribute(AutoProxyUtils.ORIGINAL_TARGET_CLASS_ATTRIBUTE) instanceof Class<?> original) {
            return userClass(original);
        }
        return beanType == null ? null : userClass(beanType);
    }

    /** 利用者が定義したクラス。プロキシやラムダ式のように名前で指定できないクラスは、実装しているインタフェースで表す。 */
    public static Class<?> userClass(Class<?> type) {
        if (!Proxy.isProxyClass(type) && !type.isHidden()) {
            return ClassUtils.getUserClass(type);
        }
        return Stream.of(type.getInterfaces()).filter(each -> !PROXY_INTERFACES.contains(each))
                .findFirst().<Class<?>>map(each -> each).orElse(type);
    }

    private boolean isPrimary(String beanName) {
        BeanDefinition definition = definition(beanName);
        return definition != null && definition.isPrimary();
    }

    private @Nullable BeanDefinition definition(String beanName) {
        ConfigurableListableBeanFactory beanFactory = applicationContext.getBeanFactory();
        return beanFactory.containsBeanDefinition(beanName) ? beanFactory.getMergedBeanDefinition(beanName) : null;
    }
}
