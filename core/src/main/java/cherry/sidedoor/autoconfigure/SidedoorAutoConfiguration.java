package cherry.sidedoor.autoconfigure;

import org.aspectj.lang.ProceedingJoinPoint;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.ApplicationContext;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.Ordered;
import org.springframework.web.servlet.DispatcherServlet;

import cherry.sidedoor.invoke.MethodInvoker;
import cherry.sidedoor.resolve.BeanResolver;
import cherry.sidedoor.resolve.ClassResolver;
import cherry.sidedoor.script.ScriptEvaluator;
import cherry.sidedoor.script.ValueConverter;
import cherry.sidedoor.stub.StubFileLoader;
import cherry.sidedoor.stub.StubInterception;
import cherry.sidedoor.stub.StubRegistry;
import cherry.sidedoor.web.ApiJson;
import cherry.sidedoor.web.ApiKey;
import cherry.sidedoor.web.ApiKeyFilter;
import cherry.sidedoor.web.SidedoorController;

/**
 * 自動構成。
 *
 * <p>AspectJ や Web のクラスを参照する Bean は、それらがないクラスパスでも起動できるよう、条件付きの別の構成クラスに置く。
 */
@AutoConfiguration
@EnableConfigurationProperties(SidedoorApiProperties.class)
public class SidedoorAutoConfiguration {

    @Bean
    ClassResolver sidedoorClassResolver(ApplicationContext applicationContext) {
        return new ClassResolver(applicationContext.getClassLoader());
    }

    @Bean
    BeanResolver sidedoorBeanResolver(ConfigurableApplicationContext applicationContext) {
        return new BeanResolver(applicationContext);
    }

    @Bean
    ScriptEvaluator sidedoorScriptEvaluator(ApplicationContext applicationContext) {
        return new ScriptEvaluator(applicationContext);
    }

    @Bean
    ValueConverter sidedoorValueConverter(ApplicationContext applicationContext) {
        return new ValueConverter(applicationContext.getClassLoader());
    }

    @Bean
    StubRegistry sidedoorStubRegistry(ClassResolver classResolver, ScriptEvaluator scriptEvaluator) {
        return new StubRegistry(classResolver, scriptEvaluator);
    }

    @Bean
    StubFileLoader sidedoorStubFileLoader(StubRegistry stubRegistry) {
        return new StubFileLoader(stubRegistry);
    }

    @Configuration(proxyBeanMethods = false)
    @ConditionalOnClass(ProceedingJoinPoint.class)
    static class InterceptionConfiguration {

        @Bean
        StubInterception sidedoorStubInterception(StubRegistry stubRegistry, ScriptEvaluator scriptEvaluator,
                ValueConverter valueConverter) {
            return new StubInterception(stubRegistry, scriptEvaluator, valueConverter);
        }
    }

    @Configuration(proxyBeanMethods = false)
    @ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
    @ConditionalOnClass(DispatcherServlet.class)
    @ConditionalOnProperty(name = "sidedoor.api.enabled", matchIfMissing = true)
    static class ApiConfiguration {

        /** 転送ヘッダの処理や文字コードの設定より後、認証などのフィルタより前。 */
        private static final int FILTER_ORDER = Ordered.HIGHEST_PRECEDENCE + 10;

        private final ApiKey apiKey;

        private final ApiJson json;

        ApiConfiguration(SidedoorApiProperties properties, ApplicationContext applicationContext) {
            this.apiKey = new ApiKey(properties.key(), properties.header());
            this.json = new ApiJson(applicationContext.getClassLoader());
        }

        @Bean
        MethodInvoker sidedoorMethodInvoker(ClassResolver classResolver, BeanResolver beanResolver,
                ScriptEvaluator scriptEvaluator, ValueConverter valueConverter) {
            return new MethodInvoker(classResolver, beanResolver, scriptEvaluator, valueConverter);
        }

        @Bean
        SidedoorController sidedoorController(ClassResolver classResolver, BeanResolver beanResolver,
                MethodInvoker methodInvoker, StubRegistry stubRegistry) {
            return new SidedoorController(classResolver, beanResolver, methodInvoker, stubRegistry, apiKey, json);
        }

        @Bean
        FilterRegistrationBean<ApiKeyFilter> sidedoorApiKeyFilter(SidedoorApiProperties properties) {
            FilterRegistrationBean<ApiKeyFilter> registration = new FilterRegistrationBean<>(
                    new ApiKeyFilter(apiKey, json));
            registration.addUrlPatterns("/sidedoor/*");
            registration.setOrder(FILTER_ORDER);
            if (properties.key() == null) {
                registration.setEnabled(false);
                LoggerFactory.getLogger(SidedoorAutoConfiguration.class).warn(
                        "sidedoor の HTTP API は保護されていません。だれでも任意のメソッドを呼び出せます。"
                                + "保護するには sidedoor.api.key に共有キーを設定してください");
            }
            return registration;
        }
    }
}
