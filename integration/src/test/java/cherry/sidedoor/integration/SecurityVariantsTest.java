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

package cherry.sidedoor.integration;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.config.Customizer.withDefaults;

import java.util.Base64;
import java.util.List;
import java.util.function.Consumer;
import java.util.stream.Stream;

import org.aspectj.lang.ProceedingJoinPoint;
import org.aspectj.lang.annotation.Around;
import org.aspectj.lang.annotation.Aspect;
import org.junit.jupiter.api.Test;
import org.springframework.boot.SpringBootConfiguration;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.data.jpa.autoconfigure.DataJpaRepositoriesAutoConfiguration;
import org.springframework.boot.hibernate.autoconfigure.HibernateJpaAutoConfiguration;
import org.springframework.boot.jdbc.autoconfigure.DataSourceAutoConfiguration;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.core.annotation.Order;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.WebSecurityCustomizer;
import org.springframework.security.core.userdetails.User;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.servlet.util.matcher.PathPatternRequestMatcher;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

import cherry.sidedoor.integration.ApiClient.Response;
import cherry.sidedoor.stub.StubInterception;
import tools.jackson.databind.JsonNode;

/** Spring Security の構成の違いを、JPA を使わない最小のアプリで試す。 */
class SecurityVariantsTest {

    @SpringBootConfiguration
    @EnableAutoConfiguration(exclude = { DataSourceAutoConfiguration.class, HibernateJpaAutoConfiguration.class,
            DataJpaRepositoriesAutoConfiguration.class })
    @EnableMethodSecurity
    @Import({ Greeting.class, HomeController.class, GreetingController.class })
    static class SecuredApplication {
    }

    static class Greeting {

        public String hello() {
            return "hello";
        }

        @PreAuthorize("hasRole('ADMIN')")
        public String secret() {
            return Thread.currentThread().getName();
        }
    }

    @RestController
    static class HomeController {

        @GetMapping("/home")
        String home() {
            return "home";
        }
    }

    @RestController
    static class GreetingController {

        private final Greeting greeting;

        GreetingController(Greeting greeting) {
            this.greeting = greeting;
        }

        @GetMapping("/greeting")
        String greeting() {
            return greeting.hello();
        }
    }

    private static void run(Class<?> configuration, Consumer<ApiClient> test, String... properties) {
        String[] arguments = Stream.concat(Stream.of("server.port=0", "server.tomcat.threads.max=1",
                "server.tomcat.threads.min-spare=1"), Stream.of(properties)).map("--"::concat).toArray(String[]::new);
        try (ConfigurableApplicationContext context = new SpringApplicationBuilder(SecuredApplication.class,
                configuration).run(arguments)) {
            test.accept(new ApiClient(context.getEnvironment().getRequiredProperty("local.server.port", int.class)));
        }
    }

    private static Response hello(ApiClient client) {
        return client.invoke(Greeting.class, "hello", null);
    }

    /** Spring Security の応答は、sidedoor のエラーコードを持たない。 */
    private static void assertRejectedByApplication(Response response) {
        assertThat(response.status()).as(response.toString()).isEqualTo(401);
        assertThat(response.headers()).containsKey("WWW-Authenticate");
        assertThat(response.body()).isEmpty();
    }

    @Test
    void 何も設定しなければすべて拒否される() {
        run(SecuredApplication.class, client -> {
            assertRejectedByApplication(client.get("/sidedoor/v1/beans"));
            assertRejectedByApplication(hello(client));
        });
    }

    /** どの構成でも、API のエラーと違って本文に code がない。 */
    @Test
    void 拒否の応答は対象アプリの認証方式によって変わる() {
        run(FormLogin.class, client -> {
            Response response = client.get("/sidedoor/v1/beans");
            assertThat(response.status()).isEqualTo(302);
            assertThat(response.headers().get("Location")).singleElement().asString().endsWith("/login");
        });
        run(WithoutLogin.class, client -> {
            Response response = client.get("/sidedoor/v1/beans");
            assertThat(response.status()).isEqualTo(403);
            assertThat(response.body()).isEmpty();
        });
    }

    @Configuration(proxyBeanMethods = false)
    static class FormLogin {

        @Bean
        SecurityFilterChain securityFilterChain(HttpSecurity http) {
            return http.authorizeHttpRequests(authorize -> authorize.anyRequest().authenticated())
                    .formLogin(withDefaults()).build();
        }
    }

    @Configuration(proxyBeanMethods = false)
    static class WithoutLogin {

        @Bean
        SecurityFilterChain securityFilterChain(HttpSecurity http) {
            return http.authorizeHttpRequests(authorize -> authorize.anyRequest().authenticated()).build();
        }
    }

    @Test
    void 共有キーは許可の設定によらず先に検証される() {
        run(SecuredApplication.class, client -> {
            assertThat(hello(client).text("/code")).isEqualTo("UNAUTHORIZED");
            assertRejectedByApplication(
                    client.send("GET", "/sidedoor/v1/beans", null, "X-Sidedoor-Api-Key", "secret"));
        }, "sidedoor.api.key=secret");
    }

    @Test
    void 許可しただけではCSRF保護でGET以外が拒否される() {
        run(WithoutCsrfExemption.class, client -> {
            assertThat(client.get("/sidedoor/v1/beans").status()).isEqualTo(200);
            assertRejectedByApplication(hello(client));
            assertRejectedByApplication(client.putStub(Greeting.class, "hello", "1"));
            assertRejectedByApplication(client.clearStubs());
        });
    }

    @Configuration(proxyBeanMethods = false)
    static class WithoutCsrfExemption {

        @Bean
        SecurityFilterChain securityFilterChain(HttpSecurity http) {
            return http.authorizeHttpRequests(authorize -> authorize.requestMatchers("/sidedoor/**").permitAll()
                    .anyRequest().authenticated()).httpBasic(withDefaults()).build();
        }
    }

    /** 文書に示した、SecurityFilterChain が複数あるときの書き方。 */
    @Test
    void 専用のSecurityFilterChainを最優先に置く() {
        run(DedicatedChain.class, client -> {
            assertThat(hello(client).text("/value")).isEqualTo("hello");
            assertThat(client.putStub(Greeting.class, "hello", "1").status()).isEqualTo(200);
            assertThat(client.clearStubs().status()).isEqualTo(200);
            assertRejectedByApplication(client.get("/home"));
            assertRejectedByApplication(client.get("/other"));
        });
    }

    @Configuration(proxyBeanMethods = false)
    static class DedicatedChain {

        @Bean
        @Order(1)
        SecurityFilterChain sidedoorSecurityFilterChain(HttpSecurity http) {
            return http
                    .securityMatcher("/sidedoor/**")
                    .authorizeHttpRequests(authorize -> authorize.anyRequest().permitAll())
                    .csrf(csrf -> csrf.disable())
                    .build();
        }

        @Bean
        @Order(2)
        SecurityFilterChain homeSecurityFilterChain(HttpSecurity http) {
            return http.securityMatcher("/home").authorizeHttpRequests(
                    authorize -> authorize.anyRequest().authenticated()).httpBasic(withDefaults()).build();
        }

        @Bean
        SecurityFilterChain defaultSecurityFilterChain(HttpSecurity http) {
            return http.authorizeHttpRequests(authorize -> authorize.anyRequest().authenticated())
                    .httpBasic(withDefaults()).build();
        }
    }

    /** Spring Boot の既定の構成は、SecurityFilterChain を1つでも定義すると働かなくなる。 */
    @Test
    void 既定の構成に専用のSecurityFilterChainだけを加えるとほかのパスの保護がなくなる() {
        run(OnlySidedoorChain.class, client -> {
            assertThat(hello(client).status()).isEqualTo(200);
            assertThat(client.get("/home").status()).isEqualTo(200);
        });
    }

    @Configuration(proxyBeanMethods = false)
    static class OnlySidedoorChain {

        @Bean
        SecurityFilterChain sidedoorSecurityFilterChain(HttpSecurity http) {
            return http.securityMatcher("/sidedoor/**")
                    .authorizeHttpRequests(authorize -> authorize.anyRequest().permitAll())
                    .csrf(csrf -> csrf.disable()).build();
        }
    }

    /** 要求を処理するスレッドは1つなので、認証が残っていれば2回目も成功してしまう。 */
    @Test
    void 保護の対象から外しても認証は次の要求へ漏れない() {
        run(Ignoring.class, client -> {
            Response authenticated = client.invoke(Greeting.class, "secret", SecurityTest.AUTHENTICATE);
            assertThat(authenticated.text("/value")).endsWith("-exec-1");
            Response next = client.invoke(Greeting.class, "secret", null);
            assertThat(next.text("/exception/type")).isEqualTo(
                    "org.springframework.security.authentication.AuthenticationCredentialsNotFoundException");
            assertRejectedByApplication(client.get("/home"));
        });
    }

    @Configuration(proxyBeanMethods = false)
    static class Ignoring {

        @Bean
        WebSecurityCustomizer webSecurityCustomizer() {
            return web -> web.ignoring().requestMatchers("/sidedoor/**");
        }

        @Bean
        SecurityFilterChain securityFilterChain(HttpSecurity http) {
            return http.authorizeHttpRequests(authorize -> authorize.anyRequest().authenticated())
                    .httpBasic(withDefaults()).build();
        }
    }

    /** 認証の引数は、どのリクエストでも同じなので、リクエストを見分ける手がかりにならない。 */
    @Test
    void 認証のたびに利用者を読んでもコントローラに入ってからの呼出しを最初の呼出しとする() {
        run(RecordedAccounts.class, client -> {
            client.send("PUT", "/sidedoor/v1/recording", "{\"enabled\": true}");
            String alice = "Basic " + Base64.getEncoder().encodeToString("alice:pass".getBytes(UTF_8));
            assertThat(client.send("GET", "/greeting", null, "Authorization", alice).body()).isEqualTo("hello");
            // 要求を処理するスレッドは1つなので、前のリクエストの記録は終わっている。
            long id = client.get("/sidedoor/v1/records").json().at("/records/0/id").longValue();
            JsonNode record = client.get("/sidedoor/v1/record?id=" + id).json();
            assertThat(record.get("calls").valueStream().map(call -> call.get("method").stringValue()))
                    .containsExactly("loadUserByUsername(java.lang.String)", "hello()");
            assertThat(record.at("/firstCall/method").stringValue()).isEqualTo("hello()");
        });
    }

    static class Accounts implements UserDetailsService {

        @Override
        public UserDetails loadUserByUsername(String username) {
            return User.withUsername(username).password("{noop}pass").authorities(List.of()).build();
        }
    }

    @Aspect
    static class AccountsAspect {

        private final StubInterception stubs;

        AccountsAspect(StubInterception stubs) {
            this.stubs = stubs;
        }

        @Around("within(cherry.sidedoor.integration.SecurityVariantsTest.Accounts)"
                + " || within(cherry.sidedoor.integration.SecurityVariantsTest.Greeting)")
        Object around(ProceedingJoinPoint pjp) throws Throwable {
            return stubs.around(pjp);
        }
    }

    @Configuration(proxyBeanMethods = false)
    @Import({ Accounts.class, AccountsAspect.class })
    static class RecordedAccounts {

        @Bean
        SecurityFilterChain securityFilterChain(HttpSecurity http) {
            return http.authorizeHttpRequests(authorize -> authorize.requestMatchers("/sidedoor/**").permitAll()
                    .anyRequest().authenticated()).csrf(csrf -> csrf.ignoringRequestMatchers("/sidedoor/**"))
                    .httpBasic(withDefaults()).build();
        }
    }

    /** Spring Boot は、文字列で書いたパスを {@code spring.mvc.servlet.path} の下のものとして扱う。 */
    @Test
    void DispatcherServletのパスを変えたアプリでは文字列の指定がAPIに当たらない() {
        run(StringMatcher.class, client -> assertRejectedByApplication(hello(client)), "spring.mvc.servlet.path=/app");
        run(ExplicitMatcher.class, client -> {
            assertThat(hello(client).text("/value")).isEqualTo("hello");
            assertRejectedByApplication(client.get("/app/home"));
        }, "spring.mvc.servlet.path=/app");
    }

    @Configuration(proxyBeanMethods = false)
    static class StringMatcher {

        @Bean
        SecurityFilterChain securityFilterChain(HttpSecurity http) {
            return http.authorizeHttpRequests(authorize -> authorize.requestMatchers("/sidedoor/**").permitAll()
                    .anyRequest().authenticated()).csrf(csrf -> csrf.ignoringRequestMatchers("/sidedoor/**"))
                    .httpBasic(withDefaults()).build();
        }
    }

    @Configuration(proxyBeanMethods = false)
    static class ExplicitMatcher {

        @Bean
        SecurityFilterChain securityFilterChain(HttpSecurity http) {
            PathPatternRequestMatcher sidedoor = PathPatternRequestMatcher.withDefaults().matcher("/sidedoor/**");
            return http.authorizeHttpRequests(authorize -> authorize.requestMatchers(sidedoor).permitAll()
                    .anyRequest().authenticated()).csrf(csrf -> csrf.ignoringRequestMatchers(sidedoor))
                    .httpBasic(withDefaults()).build();
        }
    }
}
