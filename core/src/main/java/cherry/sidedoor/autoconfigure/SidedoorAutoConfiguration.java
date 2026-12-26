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

package cherry.sidedoor.autoconfigure;

import jakarta.servlet.DispatcherType;
import jakarta.servlet.http.HttpServlet;

import org.aspectj.lang.ProceedingJoinPoint;
import org.jspecify.annotations.Nullable;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.config.ConfigurableListableBeanFactory;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBooleanProperty;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.boot.web.servlet.ServletRegistrationBean;
import org.springframework.context.ApplicationContext;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.Ordered;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

import cherry.sidedoor.invoke.MethodInvoker;
import cherry.sidedoor.record.CallRecorder;
import cherry.sidedoor.record.SecretMask;
import cherry.sidedoor.resolve.BeanResolver;
import cherry.sidedoor.resolve.ClassResolver;
import cherry.sidedoor.script.ScriptEvaluator;
import cherry.sidedoor.script.ValueConverter;
import cherry.sidedoor.stub.StubFileLoader;
import cherry.sidedoor.stub.StubInterception;
import cherry.sidedoor.stub.StubRegistry;
import cherry.sidedoor.stub.StubScriptCombiner;
import cherry.sidedoor.stub.StubScriptGenerator;
import cherry.sidedoor.web.ApiJson;
import cherry.sidedoor.web.RecordingFilter;
import cherry.sidedoor.web.RecordingInterceptor;
import cherry.sidedoor.web.RequestGuard;
import cherry.sidedoor.web.RequestGuardFilter;
import cherry.sidedoor.web.SidedoorServlet;

/**
 * 自動構成。
 *
 * <p>AspectJ や Web のクラスを参照する Bean は、それらがないクラスパスでも起動できるよう、条件付きの別の構成クラスに置く。
 */
@AutoConfiguration
@EnableConfigurationProperties({ SidedoorApiProperties.class, SidedoorRecordingProperties.class })
public class SidedoorAutoConfiguration {

    private final @Nullable ClassLoader classLoader;

    /**
     * 対象アプリのクラスローダーは、ここで1度だけ得る。{@link ApplicationContext#getClassLoader()} は、呼び出したスレッドの
     * コンテキストクラスローダーを返すことがあり、共通の {@code ForkJoinPool} などでは対象アプリのクラスが見えない。
     */
    SidedoorAutoConfiguration(ConfigurableListableBeanFactory beanFactory) {
        this.classLoader = beanFactory.getBeanClassLoader();
    }

    @Bean
    ClassResolver sidedoorClassResolver() {
        return new ClassResolver(classLoader);
    }

    @Bean
    BeanResolver sidedoorBeanResolver(ConfigurableApplicationContext applicationContext) {
        return new BeanResolver(applicationContext);
    }

    @Bean
    ScriptEvaluator sidedoorScriptEvaluator(ApplicationContext applicationContext, ValueConverter valueConverter) {
        return new ScriptEvaluator(applicationContext, classLoader, valueConverter);
    }

    @Bean
    ValueConverter sidedoorValueConverter() {
        return new ValueConverter(classLoader);
    }

    @Bean
    MethodInvoker sidedoorMethodInvoker(ClassResolver classResolver, BeanResolver beanResolver,
            ScriptEvaluator scriptEvaluator, ValueConverter valueConverter) {
        return new MethodInvoker(classResolver, beanResolver, scriptEvaluator, valueConverter);
    }

    @Bean
    StubRegistry sidedoorStubRegistry(ClassResolver classResolver, ScriptEvaluator scriptEvaluator) {
        return new StubRegistry(classResolver, scriptEvaluator);
    }

    @Bean
    StubFileLoader sidedoorStubFileLoader(StubRegistry stubRegistry) {
        return new StubFileLoader(stubRegistry);
    }

    @Bean
    CallRecorder sidedoorCallRecorder(SidedoorRecordingProperties properties) {
        return new CallRecorder(new SecretMask(properties.mask()));
    }

    @Bean
    StubScriptGenerator sidedoorStubScriptGenerator(ClassResolver classResolver, ScriptEvaluator scriptEvaluator,
            ValueConverter valueConverter) {
        return new StubScriptGenerator(classResolver, scriptEvaluator, valueConverter);
    }

    @Bean
    StubScriptCombiner sidedoorStubScriptCombiner(ScriptEvaluator scriptEvaluator) {
        return new StubScriptCombiner(scriptEvaluator);
    }

    @Configuration(proxyBeanMethods = false)
    @ConditionalOnClass(ProceedingJoinPoint.class)
    static class InterceptionConfiguration {

        @Bean
        StubInterception sidedoorStubInterception(StubRegistry stubRegistry, ScriptEvaluator scriptEvaluator,
                ValueConverter valueConverter, CallRecorder recorder) {
            return new StubInterception(stubRegistry, scriptEvaluator, valueConverter, recorder);
        }
    }

    @Configuration(proxyBeanMethods = false)
    @ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
    @ConditionalOnClass(HttpServlet.class)
    @ConditionalOnBooleanProperty(name = "sidedoor.api.enabled", matchIfMissing = true)
    static class ApiConfiguration {

        private static final String PATH = "/sidedoor";

        private static final String MAPPING = PATH + "/*";

        /** 転送ヘッダの処理や文字コードの設定より後、CORS や認証などのフィルタより前。 */
        private static final int FILTER_ORDER = Ordered.HIGHEST_PRECEDENCE + 10;

        private final RequestGuard guard;

        private final ApiJson json;

        ApiConfiguration(SidedoorApiProperties properties, ConfigurableListableBeanFactory beanFactory) {
            this.guard = new RequestGuard(properties.key(), properties.header());
            this.json = new ApiJson(beanFactory.getBeanClassLoader());
        }

        @Bean
        ServletRegistrationBean<SidedoorServlet> sidedoorServlet(ClassResolver classResolver,
                BeanResolver beanResolver, MethodInvoker methodInvoker, StubRegistry stubRegistry,
                CallRecorder recorder, StubScriptGenerator scriptGenerator, StubScriptCombiner scriptCombiner) {
            return new ServletRegistrationBean<>(new SidedoorServlet(classResolver, beanResolver, methodInvoker,
                    stubRegistry, recorder, scriptGenerator, scriptCombiner, guard, json), MAPPING);
        }

        @Bean
        FilterRegistrationBean<RequestGuardFilter> sidedoorRequestGuardFilter(SidedoorApiProperties properties) {
            if (properties.key() == null) {
                LoggerFactory.getLogger(SidedoorAutoConfiguration.class).warn(
                        "sidedoor の HTTP API は保護されていません。だれでも任意のメソッドを呼び出せます。"
                                + "保護するには sidedoor.api.key に共有キーを設定してください");
            }
            FilterRegistrationBean<RequestGuardFilter> registration = new FilterRegistrationBean<>(
                    new RequestGuardFilter(guard, json));
            registration.addUrlPatterns(MAPPING);
            registration.setOrder(FILTER_ORDER);
            return registration;
        }

        /** すべてのリクエストに掛かる。型だけで Bean を探すアプリの処理に影響しないよう、注入の候補から外す。 */
        @Bean(autowireCandidate = false)
        FilterRegistrationBean<RecordingFilter> sidedoorRecordingFilter(CallRecorder recorder) {
            FilterRegistrationBean<RecordingFilter> registration = new FilterRegistrationBean<>(
                    new RecordingFilter(recorder, PATH));
            registration.setDispatcherTypes(DispatcherType.REQUEST, DispatcherType.ASYNC, DispatcherType.ERROR);
            registration.setOrder(FILTER_ORDER);
            return registration;
        }
    }

    @Configuration(proxyBeanMethods = false)
    @ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
    @ConditionalOnClass(WebMvcConfigurer.class)
    @ConditionalOnBooleanProperty(name = "sidedoor.api.enabled", matchIfMissing = true)
    static class MvcConfiguration {

        /** アプリのインターセプタが行う認証なども除けるよう、最後に動かす。 */
        @Bean
        WebMvcConfigurer sidedoorWebMvcConfigurer(CallRecorder recorder) {
            return new WebMvcConfigurer() {

                @Override
                public void addInterceptors(InterceptorRegistry registry) {
                    registry.addInterceptor(new RecordingInterceptor(recorder)).order(Ordered.LOWEST_PRECEDENCE);
                }
            };
        }
    }
}
