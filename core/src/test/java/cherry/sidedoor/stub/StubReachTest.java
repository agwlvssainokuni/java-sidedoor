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

import static org.assertj.core.api.Assertions.assertThat;

import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.List;
import java.util.Objects;
import java.util.function.Supplier;

import org.aopalliance.intercept.MethodInterceptor;
import org.aspectj.lang.ProceedingJoinPoint;
import org.aspectj.lang.annotation.After;
import org.aspectj.lang.annotation.Around;
import org.aspectj.lang.annotation.Aspect;
import org.aspectj.lang.annotation.Before;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.aop.framework.ProxyFactory;
import org.springframework.aop.interceptor.DebugInterceptor;
import org.springframework.aop.target.AbstractBeanFactoryBasedTargetSource;
import org.springframework.aop.target.PrototypeTargetSource;
import org.springframework.beans.factory.FactoryBean;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.config.ConfigurableBeanFactory;
import org.springframework.beans.factory.config.ConfigurableListableBeanFactory;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.EnableAspectJAutoProxy;
import org.springframework.context.annotation.Lazy;
import org.springframework.context.annotation.Scope;
import org.springframework.util.ReflectionUtils;

import cherry.sidedoor.resolve.BeanCandidate;
import cherry.sidedoor.resolve.BeanResolver;
import cherry.sidedoor.resolve.ClassResolver;
import cherry.sidedoor.resolve.sub.PackagePrivateParent;
import cherry.sidedoor.script.ScriptEvaluator;
import cherry.sidedoor.script.ValueConverter;

/** 効かないスタブを見分けられること。効くか分からないものを、効かないとは言わないこと。 */
class StubReachTest {

    private static final String RANGE = "アスペクトの範囲に入っていません";

    private static final String CALLER = "このメソッドを呼んでいる Bean のメソッドに登録してください";

    interface Named {

        String name();
    }

    /** アスペクトの範囲に入っている。 */
    static class InService implements Named {

        @Override
        public String name() {
            return "original";
        }

        final String fixed() {
            return "original";
        }

        private String hidden() {
            return "original";
        }

        String callHidden() {
            return hidden();
        }

        static String util() {
            return "original";
        }
    }

    static class InChild extends PackagePrivateParent {
    }

    /** アスペクトの範囲に入っていない。 */
    static class OutService implements Named {

        @Override
        public String name() {
            return "original";
        }

        final String fixed() {
            return "original";
        }
    }

    static final class OutFinal {

        String name() {
            return "original";
        }
    }

    interface OutMapper extends Named {
    }

    interface OutClient extends Named {
    }

    /** ほかのアスペクトの範囲にだけ入っている。 */
    static class LoggedService {

        String name() {
            return "original";
        }
    }

    /** 結果を差し替えないアドバイスの範囲にだけ入っている。 */
    static class AuditedService {

        String name() {
            return "original";
        }
    }

    /** スタブを動かす、2つ目のアスペクトの範囲に入っている。 */
    static class SecondService {

        String name() {
            return "original";
        }
    }

    static class DebuggedService {

        String name() {
            return "original";
        }
    }

    interface Declared {

        String name();
    }

    /** Bean の定義には、インタフェースだけが書いてある。 */
    static class InDeclared implements Declared {

        @Override
        public String name() {
            return "original";
        }
    }

    interface Mixed {

        String name();
    }

    static class OutMixed implements Mixed {

        @Override
        public String name() {
            return "original";
        }
    }

    static final class OutFinalMixed implements Mixed {

        @Override
        public String name() {
            return "original";
        }

        String other() {
            return "original";
        }
    }

    static class OutFinalMethod implements Mixed {

        @Override
        public final String name() {
            return "original";
        }
    }

    static class InLazy {

        String name() {
            return "original";
        }
    }

    static class InPrototype {

        String name() {
            return "original";
        }
    }

    static class NotBean {

        String name() {
            return "original";
        }
    }

    static class InFactory {

        static int created;

        String name() {
            return "original";
        }
    }

    static class InFactories {

        static int created;

        String name() {
            return "original";
        }
    }

    /** 引数の実際の型で、範囲に入るかが決まる。 */
    static class InArguments {

        String name(Object value) {
            return "original";
        }
    }

    interface Marked {

        String name();
    }

    /** AspectJ で織り込まれたクラスには、このような項目がある。 */
    static class Woven implements Marked {

        @SuppressWarnings("unused")
        private static final @Nullable Object ajc$tjp_0 = null;

        @Override
        public String name() {
            return "original";
        }

        static String util() {
            return "original";
        }
    }

    @Aspect
    static class StubAspect {

        private final StubInterception stubs;

        StubAspect(StubInterception stubs) {
            this.stubs = stubs;
        }

        @Around("execution(* cherry.sidedoor.stub.StubReachTest.In*.*())"
                + " || execution(* cherry.sidedoor.stub.StubReachTest.InArguments.*(..)) && args(String)"
                + " || execution(* cherry.sidedoor.resolve.sub.PackagePrivateParent.*(..))")
        Object around(ProceedingJoinPoint pjp) throws Throwable {
            return stubs.around(pjp);
        }
    }

    /** 2つ目のアスペクト。{@link StubInterception} を使うことが、注入からは分からない。 */
    @Aspect
    static class SecondStubAspect {

        private final ObjectProvider<StubInterception> stubs;

        SecondStubAspect(ObjectProvider<StubInterception> stubs) {
            this.stubs = stubs;
        }

        @Around("execution(* cherry.sidedoor.stub.StubReachTest.SecondService.*(..))")
        Object around(ProceedingJoinPoint pjp) throws Throwable {
            return stubs.getObject().around(pjp);
        }
    }

    @Aspect
    static class LogAspect {

        @Around("execution(* cherry.sidedoor.stub.StubReachTest.LoggedService.*(..))")
        Object around(ProceedingJoinPoint pjp) throws Throwable {
            return pjp.proceed();
        }

        @Before("execution(* cherry.sidedoor.stub.StubReachTest.AuditedService.*(..))")
        void before() {
        }

        @After("execution(* cherry.sidedoor.stub.StubReachTest.AuditedService.*(..))")
        void after() {
        }
    }

    abstract static class BaseConfig {

        @Bean
        InService inService() {
            return new InService();
        }

        @Bean
        StubInterception stubInterception(StubRegistry registry, ScriptEvaluator evaluator) {
            return new StubInterception(registry, evaluator, new ValueConverter(getClass().getClassLoader()));
        }

        @Bean
        ScriptEvaluator evaluator(ConfigurableApplicationContext context) {
            return new ScriptEvaluator(context, getClass().getClassLoader());
        }

        @Bean
        StubRegistry registry(ConfigurableApplicationContext context, ScriptEvaluator evaluator) {
            return new StubRegistry(new ClassResolver(getClass().getClassLoader()), evaluator,
                    new StubReach(context.getBeanFactory(), new BeanResolver(context)));
        }
    }

    @Configuration
    @EnableAspectJAutoProxy(proxyTargetClass = true)
    static class CglibConfig extends BaseConfig {

        @Bean
        InChild inChild() {
            return new InChild();
        }

        @Bean
        OutService outService() {
            return new OutService();
        }

        @Bean
        OutFinal outFinal() {
            return new OutFinal();
        }

        /** MyBatis の Mapper のように、{@link FactoryBean} が JDK プロキシを作るもの。 */
        @Bean
        FactoryBean<OutMapper> outMapper() {
            return new FactoryBean<>() {

                @Override
                public OutMapper getObject() {
                    return (OutMapper) Proxy.newProxyInstance(getClass().getClassLoader(),
                            new Class<?>[] { OutMapper.class }, (_, _, _) -> "original");
                }

                @Override
                public Class<?> getObjectType() {
                    return OutMapper.class;
                }
            };
        }

        @Bean
        Supplier<String> lambda() {
            return () -> "original";
        }

        /** ほかの Bean に注入されているので、中身も作られている。 */
        @Bean
        List<OutMapper> outMappers(OutMapper outMapper) {
            return List.of(outMapper);
        }

        @Bean
        LoggedService loggedService() {
            return new LoggedService();
        }

        @Bean
        AuditedService auditedService() {
            return new AuditedService();
        }

        @Bean
        SecondService secondService() {
            return new SecondService();
        }

        @Bean
        Object debugged() {
            ProxyFactory factory = new ProxyFactory(new DebuggedService());
            factory.setProxyTargetClass(true);
            factory.addAdvice(new DebugInterceptor());
            return factory.getProxy();
        }

        /** 宣言的な HTTP クライアントのように、実体のないプロキシ。 */
        @Bean
        Object client() {
            return ProxyFactory.getProxy(OutClient.class, (MethodInterceptor) new DebugInterceptor());
        }

        @Bean
        Mixed outMixed() {
            return new OutMixed();
        }

        @Bean
        Mixed zFinal() {
            return new OutFinalMixed();
        }

        @Bean
        @Lazy
        Declared declared() {
            return new InDeclared();
        }

        @Bean
        @Lazy
        InLazy inLazy() {
            return new InLazy();
        }

        @Bean
        @Scope(ConfigurableBeanFactory.SCOPE_PROTOTYPE)
        InPrototype inPrototype() {
            return new InPrototype();
        }

        /** だれにも注入されていないので、中身は作られていない。 */
        @Bean
        FactoryBean<InFactory> inFactory() {
            return new FactoryBean<>() {

                @Override
                public InFactory getObject() {
                    InFactory.created++;
                    return new InFactory();
                }

                @Override
                public Class<?> getObjectType() {
                    return InFactory.class;
                }
            };
        }

        /** {@link FactoryBean} は1つでも、Bean は呼ぶたびに作られる。 */
        @Bean
        FactoryBean<InFactories> inFactories() {
            return new FactoryBean<>() {

                @Override
                public InFactories getObject() {
                    InFactories.created++;
                    return new InFactories();
                }

                @Override
                public Class<?> getObjectType() {
                    return InFactories.class;
                }

                @Override
                public boolean isSingleton() {
                    return false;
                }
            };
        }

        @Bean
        List<InFactories> factories(InFactories first) {
            return List.of(first);
        }

        @Bean
        InArguments inArguments() {
            return new InArguments();
        }

        @Bean
        Woven woven() {
            return new Woven();
        }

        @Bean
        StubAspect stubAspect(StubInterception stubs) {
            return new StubAspect(stubs);
        }

        @Bean
        SecondStubAspect secondStubAspect(ObjectProvider<StubInterception> stubs) {
            return new SecondStubAspect(stubs);
        }

        @Bean
        LogAspect logAspect() {
            return new LogAspect();
        }
    }

    @Configuration
    @EnableAspectJAutoProxy(proxyTargetClass = false)
    static class JdkConfig extends BaseConfig {

        @Bean
        Mixed outMixed() {
            return new OutFinalMixed();
        }

        @Bean
        Mixed outMethod() {
            return new OutFinalMethod();
        }

        @Bean
        StubAspect stubAspect(StubInterception stubs) {
            return new StubAspect(stubs);
        }
    }

    /** 手で作ったプロキシだけのもの。 */
    @Configuration
    static class ProxyConfig extends BaseConfig {

        @Bean
        Object opaque() {
            ProxyFactory factory = new ProxyFactory(new OutService());
            factory.setProxyTargetClass(true);
            factory.setOpaque(true);
            return factory.getProxy();
        }

        @Bean
        @Scope(ConfigurableBeanFactory.SCOPE_PROTOTYPE)
        LoggedService loggedTarget() {
            return new LoggedService();
        }

        /** 呼ぶたびに、実体が変わるもの。 */
        @Bean
        Object swapping(ConfigurableListableBeanFactory beanFactory) {
            AbstractBeanFactoryBasedTargetSource source = new PrototypeTargetSource();
            source.setTargetBeanName("loggedTarget");
            source.setBeanFactory(beanFactory);
            ProxyFactory factory = new ProxyFactory();
            factory.setTargetSource(source);
            factory.setProxyTargetClass(true);
            return factory.getProxy();
        }

        @Bean
        Object own() {
            ProxyFactory factory = new ProxyFactory(new DebuggedService());
            factory.setProxyTargetClass(true);
            factory.addAdvice((MethodInterceptor) invocation -> "own");
            return factory.getProxy();
        }

        /** 外側のプロキシではなく、内側のプロキシでだけ横取りするもの。 */
        @Bean
        InPrototype nested() {
            return nested(new InPrototype(), invocation -> "inner");
        }

        @Bean
        InLazy nestedOut() {
            return nested(new InLazy(), new DebugInterceptor());
        }

        @SuppressWarnings("unchecked")
        private static <T> T nested(T target, MethodInterceptor interceptor) {
            ProxyFactory inner = new ProxyFactory(target);
            inner.setProxyTargetClass(true);
            inner.addAdvice(interceptor);
            ProxyFactory outer = new ProxyFactory(inner.getProxy());
            outer.setProxyTargetClass(true);
            outer.addAdvice(new DebugInterceptor());
            return (T) outer.getProxy();
        }
    }

    private @Nullable AnnotationConfigApplicationContext context;

    @AfterEach
    void close() {
        if (context != null) {
            context.close();
        }
    }

    private AnnotationConfigApplicationContext start(Class<?> config) {
        AnnotationConfigApplicationContext started = new AnnotationConfigApplicationContext(config);
        context = started;
        return started;
    }

    private static @Nullable String reason(ConfigurableApplicationContext context, Class<?> type, String method) {
        return context.getBean(StubRegistry.class).register(type.getName(), method, "'stub'").ineffective();
    }

    /** 判定と、実際に効くかどうかが合っていることも確かめる。 */
    private static void assertIneffective(ConfigurableApplicationContext context, Class<?> type, String method,
            Supplier<String> call, String... reason) {
        assertThat(reason(context, type, method)).as("%s#%s", type.getName(), method).contains(reason);
        assertThat(call.get()).isEqualTo("original");
    }

    private static void assertEffective(ConfigurableApplicationContext context, Class<?> type, String method,
            Supplier<String> call) {
        assertThat(reason(context, type, method)).as("%s#%s", type.getName(), method).isNull();
        assertThat(call.get()).isEqualTo("stub");
    }

    @Test
    void プロキシで横取りできないメソッドは理由を返す() {
        ConfigurableApplicationContext app = start(CglibConfig.class);
        InService service = app.getBean(InService.class);
        assertEffective(app, InService.class, "name", service::name);
        assertIneffective(app, InService.class, "fixed", service::fixed, "final のメソッドには効きません", CALLER);
        assertIneffective(app, InService.class, "hidden", service::callHidden, "private のメソッドには効きません", CALLER);
        assertIneffective(app, InService.class, "util", InService::util, "static のメソッドには効きません", CALLER);
        // 別のパッケージの、公開していないメソッド。
        assertThat(reason(app, InChild.class, "describe")).contains("プロキシを通らないメソッド", CALLER);
    }

    @Test
    void アスペクトの範囲の外のメソッドは理由を返す() {
        ConfigurableApplicationContext app = start(CglibConfig.class);
        OutService service = app.getBean(OutService.class);
        assertIneffective(app, OutService.class, "name", service::name, RANGE, "ポイントカット");
        // 範囲に加えても効かないものは、そのことを先に知らせる。
        assertIneffective(app, OutService.class, "fixed", service::fixed, "final のメソッド");
        assertIneffective(app, OutFinal.class, "name", app.getBean(OutFinal.class)::name, "final のクラス", CALLER);
        // JDK プロキシやラムダ式のクラスは final だが、範囲に加えれば効く。
        assertIneffective(app, OutMapper.class, "name", app.getBean(OutMapper.class)::name, RANGE);
        assertThat(reason(app, Supplier.class, "get")).contains(RANGE);
        assertThat(reason(app, OutClient.class, "name")).contains(RANGE);
        // 掛かっているのが、スタブを動かすはずのないアドバイスだけ。
        assertIneffective(app, AuditedService.class, "name", app.getBean(AuditedService.class)::name, RANGE);
        assertIneffective(app, DebuggedService.class, "name", app.getBean(DebuggedService.class)::name, RANGE);
    }

    /** どれがスタブを動かすアスペクトかは、確実には分からない。ほかのアスペクトかもしれなくても、効かないとは言わない。 */
    @Test
    void アスペクトが掛かっていれば理由を返さない() {
        ConfigurableApplicationContext app = start(CglibConfig.class);
        assertEffective(app, SecondService.class, "name", app.getBean(SecondService.class)::name);
        assertThat(reason(app, LoggedService.class, "name")).isNull();
    }

    /** 範囲に加えれば効くものがあるのに、final だからと諦めさせない。 */
    @Test
    void Beanによって理由が違えば範囲の外であることを知らせる() {
        ConfigurableApplicationContext app = start(CglibConfig.class);
        assertThat(reason(app, Mixed.class, "name")).contains(RANGE);
        assertThat(reason(app, OutFinalMixed.class, "name")).contains("final のクラス");
    }

    @Test
    void 引数の実際の型で範囲が決まるメソッドは理由を返さない() {
        ConfigurableApplicationContext app = start(CglibConfig.class);
        InArguments service = app.getBean(InArguments.class);
        assertEffective(app, InArguments.class, "name", () -> service.name("a"));
        assertThat(service.name(1)).isEqualTo("original");
    }

    /** 範囲の中と外の、どちらの Bean もあるので、範囲の中のものには効く。 */
    @Test
    void どれかのBeanに効けば理由を返さない() {
        ConfigurableApplicationContext app = start(CglibConfig.class);
        assertEffective(app, Named.class, "name", app.getBean(InService.class)::name);
    }

    @Test
    void Beanでないクラスは理由を返す() {
        ConfigurableApplicationContext app = start(CglibConfig.class);
        assertIneffective(app, NotBean.class, "name", new NotBean()::name, "このクラスの Bean が見つかりません");
        // 親のコンテキストの Bean かもしれない。
        try (AnnotationConfigApplicationContext child = new AnnotationConfigApplicationContext()) {
            child.setParent(app);
            child.refresh();
            StubReach reach = new StubReach(child.getBeanFactory(), new BeanResolver(child));
            assertThat(reach.ineffective(NotBean.class, method(NotBean.class))).isNull();
        }
    }

    private static Method method(Class<?> type) {
        return Objects.requireNonNull(ReflectionUtils.findMethod(type, "name"));
    }

    @Test
    void 作られていないBeanは作らずに理由も返さない() {
        ConfigurableApplicationContext app = start(CglibConfig.class);
        assertThat(reason(app, InPrototype.class, "name")).isNull();
        assertThat(reason(app, InLazy.class, "name")).isNull();
        assertThat(app.getBeanFactory().containsSingleton("inLazy")).isFalse();
        int created = InFactory.created;
        assertThat(reason(app, InFactory.class, "name")).isNull();
        assertThat(InFactory.created).isEqualTo(created);
        int createdMany = InFactories.created;
        assertThat(reason(app, InFactories.class, "name")).isNull();
        assertThat(InFactories.created).isEqualTo(createdMany);
        assertEffective(app, InLazy.class, "name", () -> app.getBean(InLazy.class).name());
        // 作られるまで、クラスが分からない。
        assertEffective(app, InDeclared.class, "name", () -> app.getBean(Declared.class).name());
    }

    @Test
    void 織り込まれたクラスはプロキシでなくても理由を返さない() {
        ConfigurableApplicationContext app = start(CglibConfig.class);
        assertThat(reason(app, Woven.class, "name")).isNull();
        assertThat(reason(app, Woven.class, "util")).isNull();
        assertThat(reason(app, Marked.class, "name")).isNull();
    }

    @Test
    void JDKプロキシではインタフェースのメソッドにだけ効く() {
        ConfigurableApplicationContext app = start(JdkConfig.class);
        Named named = app.getBean(Named.class);
        assertEffective(app, InService.class, "name", named::name);
        assertEffective(app, Named.class, "name", named::name);
        assertThat(reason(app, InService.class, "callHidden")).contains("インタフェースにない", CALLER);
        assertThat(reason(app, InService.class, "fixed")).contains("final のメソッド");
        // JDK プロキシなら、final でも、範囲に加えれば効く。
        assertThat(reason(app, OutFinalMixed.class, "name")).contains(RANGE);
        assertThat(reason(app, OutFinalMethod.class, "name")).contains(RANGE);
        assertThat(reason(app, OutFinalMixed.class, "other")).contains("final のクラス");
    }

    @Test
    void 手で作ったプロキシも内側まで調べ分からなければ理由を返さない() {
        ConfigurableApplicationContext app = start(ProxyConfig.class);
        assertThat(reason(app, InService.class, "name")).contains(RANGE);
        assertThat(reason(app, OutService.class, "name")).isNull();
        assertThat(reason(app, DebuggedService.class, "name")).isNull();
        assertThat(reason(app, InPrototype.class, "name")).isNull();
        assertThat(reason(app, InLazy.class, "name")).contains(RANGE);
        assertThat(new StubReach(app.getBeanFactory(), new BeanResolver(app) {
            @Override
            public List<BeanCandidate> candidates(@Nullable Class<?> type) {
                return List.of(new BeanCandidate("swapping", "x"));
            }
        }).ineffective(LoggedService.class, method(LoggedService.class))).isNull();
    }

    @Test
    void 調べられなくても登録はできる() {
        ConfigurableApplicationContext app = start(CglibConfig.class);
        BeanResolver failing = new BeanResolver(app) {
            @Override
            public List<BeanCandidate> candidates(@Nullable Class<?> type) {
                throw new IllegalStateException("調べられません");
            }
        };
        assertThat(new StubReach(app.getBeanFactory(), failing).ineffective(OutService.class, method(OutService.class)))
                .isNull();
    }

    @Test
    void 一度でも動けば理由を返さない() {
        Stub ran = new Stub(OutService.class, method(OutService.class), "", "1", "理由");
        assertThat(ran.ineffective()).isEqualTo("理由");
        ran.countRun();
        assertThat(ran.ineffective()).isNull();
        Stub skipped = new Stub(OutService.class, method(OutService.class), "", "1", "理由");
        skipped.countSkipped();
        assertThat(skipped.ineffective()).isNull();
    }
}
