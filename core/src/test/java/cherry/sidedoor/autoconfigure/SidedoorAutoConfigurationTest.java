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

import static org.assertj.core.api.Assertions.assertThatExceptionOfType;
import jakarta.servlet.http.HttpServlet;
import jakarta.servlet.ServletOutputStream;
import java.util.concurrent.atomic.AtomicInteger;
import java.io.UncheckedIOException;
import java.io.IOException;
import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.stream.Stream;

import jakarta.servlet.DispatcherType;
import jakarta.servlet.Filter;
import jakarta.servlet.Servlet;

import org.aspectj.lang.ProceedingJoinPoint;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.context.ApplicationContext;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.context.annotation.ImportCandidates;
import org.springframework.boot.jackson.autoconfigure.JacksonAutoConfiguration;
import org.springframework.boot.test.context.FilteredClassLoader;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.boot.test.context.runner.ReactiveWebApplicationContextRunner;
import org.springframework.boot.test.context.runner.WebApplicationContextRunner;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.boot.web.servlet.ServletRegistrationBean;
import org.springframework.boot.webmvc.autoconfigure.DispatcherServletAutoConfiguration;
import org.springframework.boot.webmvc.autoconfigure.WebMvcAutoConfiguration;
import org.springframework.context.ApplicationContext;
import org.springframework.core.convert.ConversionService;
import org.springframework.core.env.MapPropertySource;
import org.springframework.core.env.SystemEnvironmentPropertySource;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.web.context.WebApplicationContext;
import org.springframework.web.servlet.DispatcherServlet;
import org.springframework.web.servlet.HandlerMapping;

import cherry.sidedoor.invoke.MethodInvoker;
import cherry.sidedoor.record.CallRecorder;
import cherry.sidedoor.record.SecretMask;
import cherry.sidedoor.stub.StubFileLoader;
import cherry.sidedoor.stub.StubInterception;
import cherry.sidedoor.web.RecordingFilter;
import tools.jackson.databind.ObjectMapper;

@ExtendWith(OutputCaptureExtension.class)
class SidedoorAutoConfigurationTest {

    private static final AutoConfigurations SIDEDOOR = AutoConfigurations.of(SidedoorAutoConfiguration.class);

    private static final String API = "sidedoorServlet";

    private static final String UNPROTECTED = "sidedoor の HTTP API は保護されていません";

    private final WebApplicationContextRunner web = new WebApplicationContextRunner().withConfiguration(SIDEDOOR);

    private final ApplicationContextRunner nonWeb = new ApplicationContextRunner().withConfiguration(SIDEDOOR);

    @Test
    void 自動構成の一覧に登録されている() {
        assertThat(ImportCandidates
                .load(AutoConfiguration.class, getClass().getClassLoader()))
                .contains(SidedoorAutoConfiguration.class.getName());
    }

    @Test
    void ServletのWebアプリではすべての部品を登録する() {
        web.run(context -> assertThat(context).hasNotFailed()
                .hasBean(API)
                .hasSingleBean(StubInterception.class)
                .hasSingleBean(StubFileLoader.class));
    }

    @Test
    void Webアプリでなければ部品だけを登録する(CapturedOutput output) {
        nonWeb.run(context -> assertThat(context).hasNotFailed()
                .doesNotHaveBean(API)
                .doesNotHaveBean(FilterRegistrationBean.class)
                .hasSingleBean(MethodInvoker.class)
                .hasSingleBean(StubInterception.class)
                .hasSingleBean(StubFileLoader.class));
        new ReactiveWebApplicationContextRunner().withConfiguration(SIDEDOOR)
                .run(context -> assertThat(context).hasNotFailed().doesNotHaveBean(API));
        assertThat(output).doesNotContain(UNPROTECTED);
    }

    @Test
    void Webのクラスがなくても起動できる() {
        nonWeb.withClassLoader(new FilteredClassLoader(Servlet.class, DispatcherServlet.class,
                WebApplicationContext.class))
                .run(context -> assertThat(context).hasNotFailed()
                        .hasSingleBean(StubInterception.class)
                        .doesNotHaveBean(API));
    }

    @Test
    void SpringMVCがなくてもAPIを使える() {
        web.withClassLoader(new FilteredClassLoader(DispatcherServlet.class))
                .run(context -> assertThat(context).hasNotFailed().hasBean(API));
    }

    @Test
    void AspectJがなくても起動できる() {
        web.withClassLoader(new FilteredClassLoader(ProceedingJoinPoint.class))
                .run(context -> assertThat(context).hasNotFailed()
                        .hasBean(API)
                        .hasSingleBean(StubFileLoader.class)
                        .doesNotHaveBean(StubInterception.class));
    }

    @ParameterizedTest
    @ValueSource(strings = { "false", "FALSE", "off", "no", "0" })
    void enabledが偽ならAPIを登録しない(String enabled, CapturedOutput output) {
        web.withPropertyValues("sidedoor.api.enabled=" + enabled)
                .run(context -> assertThat(context).hasNotFailed()
                        .doesNotHaveBean(API)
                        .doesNotHaveBean(FilterRegistrationBean.class)
                        .hasSingleBean(StubInterception.class));
        assertThat(output).doesNotContain(UNPROTECTED);
    }

    @ParameterizedTest
    @ValueSource(strings = { "true", "TRUE" })
    void enabledが真ならAPIを登録する(String enabled) {
        web.withPropertyValues("sidedoor.api.enabled=" + enabled)
                .run(context -> assertThat(context).hasBean(API));
    }

    @Test
    void 共有キーがなければ警告する(CapturedOutput output) {
        web.run(context -> assertThat(context).hasNotFailed());
        assertThat(output).contains(UNPROTECTED);
    }

    @ParameterizedTest
    // "false" は、条件付きの構成では項目がないものとして扱われやすい値。
    @ValueSource(strings = { "secret", "false" })
    void 共有キーがあれば警告しない(String key, CapturedOutput output) {
        web.withPropertyValues("sidedoor.api.key=" + key).run(context -> assertThat(context).hasNotFailed());
        assertThat(output).doesNotContain(UNPROTECTED);
    }

    @Test
    void 共有キーを検証するフィルタはAPIのパスだけに登録する() {
        web.run(context -> {
            FilterRegistrationBean<?> registration = context.getBean(FilterRegistrationBean.class);
            assertThat(registration.getUrlPatterns()).containsExactly("/sidedoor/*");
            // Spring Security のフィルタ(既定の順序は -100)より前に動かす。
            assertThat(registration.getOrder()).isLessThan(-100);
            // Filter 型の Bean にすると、すべてのパスに登録されてしまう。
            assertThat(context).doesNotHaveBean(Filter.class);
        });
    }

    /** 認証のフィルタなどが返した最終的なステータスを得るため、それらの外側で動かす。 */
    @Test
    void 記録のフィルタはすべてのパスにSpringSecurityより前に登録する() {
        web.run(context -> {
            FilterRegistrationBean<?> registration = context.getBean("sidedoorRecordingFilter",
                    FilterRegistrationBean.class);
            assertThat(registration.getFilter()).isInstanceOf(RecordingFilter.class);
            assertThat(registration.getUrlPatterns()).as("指定しなければすべてのパス").isEmpty();
            assertThat(registration.getOrder()).isLessThan(-100);
            assertThat(registration.determineDispatcherTypes()).containsExactlyInAnyOrder(DispatcherType.REQUEST,
                    DispatcherType.ASYNC, DispatcherType.ERROR);
        });
    }

    /** 横取り点を作れないので、記録は増えないが、API は失敗しない。 */
    @Test
    void AspectJがなくても記録のAPIを使える() {
        web.withClassLoader(new FilteredClassLoader(ProceedingJoinPoint.class)).run(context -> {
            MockHttpServletRequest request = new MockHttpServletRequest("PUT", "/sidedoor/v1/recording");
            request.setPathInfo("/v1/recording");
            request.setContentType("application/json");
            request.setContent("{\"enabled\": true}".getBytes(StandardCharsets.UTF_8));
            MockHttpServletResponse response = new MockHttpServletResponse();
            context.getBean("sidedoorServlet", ServletRegistrationBean.class).getServlet().service(request, response);
            assertThat(response.getContentAsString()).startsWith("{\"enabled\":true,");
            assertThat(context.getBean(CallRecorder.class).isEnabled()).isTrue();
        });
    }

    /** ダウンロードを途中でやめたとき。書きかけの ZIP に、エラーの JSON を重ねない。 */
    @Test
    void ZIPを書き始めてからの失敗はエラーの応答にしない() {
        web.run(context -> {
            MockHttpServletRequest request = new MockHttpServletRequest("GET", "/sidedoor/v1/stub-archive");
            request.setPathInfo("/v1/stub-archive");
            AtomicInteger opened = new AtomicInteger();
            MockHttpServletResponse response = new MockHttpServletResponse() {
                @Override
                public ServletOutputStream getOutputStream() {
                    opened.incrementAndGet();
                    throw new UncheckedIOException(new IOException("切断"));
                }
            };
            HttpServlet servlet = (HttpServlet) context.getBean("sidedoorServlet", ServletRegistrationBean.class).getServlet();
            assertThatExceptionOfType(UncheckedIOException.class).isThrownBy(() -> servlet.service(request, response));
            assertThat(opened).hasValue(1);
            assertThat(response.getContentType()).isEqualTo("application/zip");
        });
    }

    @Test
    void 記録で隠す値の名前を設定できる() {
        web.run(context -> assertThat(maskedNames(context)).isEqualTo(SecretMask.DEFAULT_NAMES));
        web.withPropertyValues("sidedoor.recording.mask=password, token")
                .run(context -> assertThat(maskedNames(context)).containsExactly("password", "token"));
        web.withPropertyValues("sidedoor.recording.mask[0]=password", "sidedoor.recording.mask[1]=token")
                .run(context -> assertThat(maskedNames(context)).containsExactly("password", "token"));
        web.withPropertyValues("sidedoor.recording.mask=").run(context -> assertThat(maskedNames(context)).isEmpty());
        web.withPropertyValues("sidedoor.recording.mask=password,_")
                .run(context -> assertThat(context).getFailure().rootCause().hasMessageContaining("[password, _]"));
    }

    private static List<String> maskedNames(ApplicationContext context) {
        return context.getBean(CallRecorder.class).maskedNames();
    }

    @ParameterizedTest
    @ValueSource(strings = { "", " ", "\t", "　" })
    void 共有キーが空文字や空白だけなら起動に失敗する(String key) {
        for (var runner : Stream.of(web, web.withPropertyValues("sidedoor.api.enabled=false")).toList()) {
            runner.withInitializer(context -> context.getEnvironment().getPropertySources().addFirst(
                    new MapPropertySource("test", Map.of("sidedoor.api.key", key))))
                    .run(context -> assertThat(context).getFailure().rootCause()
                            .hasMessageContaining("sidedoor.api.key"));
        }
    }

    @Test
    void 環境変数の空文字でも起動に失敗する() {
        web.withInitializer(context -> context.getEnvironment().getPropertySources().addFirst(
                new SystemEnvironmentPropertySource("systemEnvironment",
                        Map.of("SIDEDOOR_API_KEY", ""))))
                .run(context -> assertThat(context).hasFailed());
    }

    @Test
    void ヘッダ名が空白だけなら起動に失敗する() {
        web.withPropertyValues("sidedoor.api.header=").run(context -> assertThat(context).hasFailed());
    }

    @Test
    void 設定の文字列表現に共有キーを含めない() {
        assertThat(new SidedoorApiProperties(true, "secret", "X").toString()).doesNotContain("secret");
    }

    @Test
    void 対象アプリの構成を変えるBeanを増やさない() {
        WebApplicationContextRunner base = new WebApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(JacksonAutoConfiguration.class, WebMvcAutoConfiguration.class,
                        DispatcherServletAutoConfiguration.class));
        base.run(before -> base.withConfiguration(SIDEDOOR).run(after -> {
            for (Class<?> type : new Class<?>[] { ObjectMapper.class, ConversionService.class, Filter.class,
                    Servlet.class, HandlerMapping.class }) {
                assertThat(names(after, type)).isEqualTo(names(before, type));
            }
            assertThat(Stream.of(after.getBeanDefinitionNames())
                    .filter(name -> !before.containsBeanDefinition(name))).allMatch(
                            name -> name.startsWith("sidedoor") || name.contains("cherry.sidedoor")
                                    || name.startsWith("org.springframework.boot.context"));
        }));
    }

    private static String[] names(ApplicationContext context, Class<?> type) {
        return context.getBeanNamesForType(type);
    }
}
