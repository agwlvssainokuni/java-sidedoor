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

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;

import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;

import org.aopalliance.intercept.MethodInterceptor;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.aop.framework.autoproxy.BeanNameAutoProxyCreator;
import org.springframework.aop.support.AopUtils;
import org.springframework.beans.factory.FactoryBean;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Lazy;
import org.springframework.context.annotation.Primary;

import cherry.sidedoor.ErrorCode;
import cherry.sidedoor.SidedoorException;

class BeanResolverTest {

    static final AtomicInteger LAZY_CREATED = new AtomicInteger();

    interface Service {

        default void run() {
        }
    }

    static class ServiceA implements Service {
    }

    static class ServiceB implements Service {
    }

    static class Plain {
    }

    interface Printer {
    }

    static class Scanner {
    }

    static class LaserPrinter implements Printer {
    }

    static class LazyBean {

        LazyBean() {
            LAZY_CREATED.incrementAndGet();
        }
    }

    static class Product {
    }

    static class LazyProductFactory implements FactoryBean<Product> {

        LazyProductFactory() {
            LAZY_CREATED.incrementAndGet();
        }

        @Override
        public Product getObject() {
            return new Product();
        }

        @Override
        public Class<?> getObjectType() {
            return Product.class;
        }
    }

    @Configuration
    static class Config {

        @Bean
        ServiceA jdkA() {
            return new ServiceA();
        }

        @Bean
        ServiceB jdkB1() {
            return new ServiceB();
        }

        @Bean
        ServiceB jdkB2() {
            return new ServiceB();
        }

        @Bean
        Plain cglibPlain() {
            return new Plain();
        }

        @Bean
        @Primary
        Printer mainPrinter() {
            return new LaserPrinter();
        }

        @Bean
        Printer subPrinter() {
            return new LaserPrinter();
        }

        @Bean
        @Primary
        Scanner scanner1() {
            return new Scanner();
        }

        @Bean
        @Primary
        Scanner scanner2() {
            return new Scanner();
        }

        @Bean
        Supplier<String> lambda() {
            return () -> "";
        }

        @Bean
        @Lazy
        LazyBean lazyBean() {
            return new LazyBean();
        }

        @Bean
        @Lazy
        LazyProductFactory product() {
            return new LazyProductFactory();
        }

        @Bean
        static BeanNameAutoProxyCreator jdkProxies() {
            BeanNameAutoProxyCreator creator = new BeanNameAutoProxyCreator();
            creator.setBeanNames("jdk*", "cglib*");
            creator.setInterceptorNames("interceptor");
            return creator;
        }

        @Bean
        static MethodInterceptor interceptor() {
            return invocation -> invocation.proceed();
        }
    }

    private AnnotationConfigApplicationContext context;

    private BeanResolver resolver;

    @BeforeEach
    void setUp() {
        LAZY_CREATED.set(0);
        context = new AnnotationConfigApplicationContext(Config.class);
        resolver = new BeanResolver(context);
    }

    @AfterEach
    void tearDown() {
        context.close();
    }

    private void assertFails(ErrorCode code, Class<?> type, @Nullable String beanName, String... candidates) {
        assertThatExceptionOfType(SidedoorException.class).isThrownBy(() -> resolver.resolve(type, beanName))
                .satisfies(e -> assertThat(e.code()).isEqualTo(code))
                .satisfies(e -> assertThat(e.candidates()).containsExactly(candidates));
    }

    @Test
    void 型だけでBeanを決める() {
        assertThat(resolver.resolve(Plain.class, null)).isSameAs(context.getBean("cglibPlain"));
        assertThat(resolver.resolve(Plain.class, " ")).isSameAs(context.getBean("cglibPlain"));
    }

    @Test
    void 複数あればPrimaryを使う() {
        assertThat(resolver.resolve(Printer.class, null)).isSameAs(context.getBean("mainPrinter"));
        assertThat(resolver.resolve(LaserPrinter.class, null)).isSameAs(context.getBean("mainPrinter"));
        assertThat(resolver.resolve(Printer.class, "subPrinter")).isSameAs(context.getBean("subPrinter"));
    }

    @Test
    void JDKプロキシのBeanを実装クラスで指定できる() {
        Object proxy = context.getBean("jdkA");
        assertThat(AopUtils.isJdkDynamicProxy(proxy)).isTrue();
        assertThat(resolver.resolve(ServiceA.class, null)).isSameAs(proxy);
        assertThat(resolver.resolve(ServiceA.class, "jdkA")).isSameAs(proxy);
        assertThat(resolver.resolve(Service.class, "jdkA")).isSameAs(proxy);
    }

    @Test
    void 一つに決まらなければ候補を付けて失敗する() {
        assertFails(ErrorCode.BEAN_AMBIGUOUS, Service.class, null, "jdkA", "jdkB1", "jdkB2");
        assertFails(ErrorCode.BEAN_AMBIGUOUS, ServiceB.class, null, "jdkB1", "jdkB2");
        assertFails(ErrorCode.BEAN_AMBIGUOUS, Scanner.class, null, "scanner1", "scanner2");
    }

    @Test
    void 条件に合わなければBEAN_NOT_FOUNDになる() {
        assertFails(ErrorCode.BEAN_NOT_FOUND, String.class, null);
        assertFails(ErrorCode.BEAN_NOT_FOUND, Plain.class, "none");
        assertFails(ErrorCode.BEAN_NOT_FOUND, Plain.class, "jdkA");
    }

    @Test
    void 候補には利用者のクラス名を返す() {
        assertThat(resolver.candidates(null)).contains(
                new BeanCandidate("jdkA", ServiceA.class.getName()),
                new BeanCandidate("cglibPlain", Plain.class.getName()),
                new BeanCandidate("mainPrinter", LaserPrinter.class.getName()),
                new BeanCandidate("lambda", Supplier.class.getName()),
                new BeanCandidate("lazyBean", LazyBean.class.getName()),
                new BeanCandidate("product", Product.class.getName()));
        assertThat(resolver.candidates(null)).extracting(BeanCandidate::beanName).isSorted();
        assertThat(resolver.candidates(null)).extracting(BeanCandidate::className).noneMatch(name -> name.contains("$$"));
    }

    @Test
    void 候補を型で絞り込める() {
        assertThat(resolver.candidates(Service.class)).extracting(BeanCandidate::beanName)
                .containsExactly("jdkA", "jdkB1", "jdkB2");
        assertThat(resolver.candidates(ServiceB.class)).extracting(BeanCandidate::beanName)
                .containsExactly("jdkB1", "jdkB2");
        assertThat(resolver.candidates(List.class)).isEmpty();
    }

    @Test
    void 候補を挙げても遅延Beanを初期化しない() {
        resolver.candidates(null);
        resolver.candidates(LazyBean.class);
        assertThat(LAZY_CREATED).hasValue(0);
    }
}
