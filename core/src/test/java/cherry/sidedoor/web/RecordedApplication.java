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

package cherry.sidedoor.web;

import java.io.IOException;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import jakarta.servlet.AsyncContext;
import jakarta.servlet.FilterChain;
import jakarta.servlet.RequestDispatcher;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import org.aspectj.lang.ProceedingJoinPoint;
import org.aspectj.lang.annotation.Around;
import org.aspectj.lang.annotation.Aspect;
import org.springframework.boot.SpringBootConfiguration;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.boot.webmvc.error.ErrorController;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.filter.OncePerRequestFilter;
import org.springframework.web.servlet.HandlerInterceptor;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

import cherry.sidedoor.stub.StubInterception;

/** 呼出しを記録される対象アプリ。 */
@SpringBootConfiguration
@EnableAutoConfiguration
@Import({ RecordedApplication.Endpoints.class, RecordedApplication.Errors.class, RecordedApplication.StubAspect.class })
class RecordedApplication {

    static class Items {

        Optional<String> find(int id) {
            return id == 0 ? Optional.empty() : Optional.of("item" + id);
        }
    }

    static class ItemService {

        private final Items items;

        ItemService(Items items) {
            this.items = items;
        }

        String load(int id) {
            return items.find(id).orElseThrow(() -> new IllegalStateException("ありません: " + id));
        }

        void nothing() {
        }

        /** エラー画面と認証のフィルタから呼ばれる。 */
        String describe(int status) {
            return "status" + status;
        }

        /** 認証のフィルタとインターセプタから呼ばれる。 */
        String authenticate(String by) {
            return "user:" + by;
        }
    }

    @Aspect
    static class StubAspect {

        private final StubInterception stubs;

        StubAspect(StubInterception stubs) {
            this.stubs = stubs;
        }

        @Around("execution(* cherry.sidedoor.web.RecordedApplication.Item*.*(..))")
        Object around(ProceedingJoinPoint pjp) throws Throwable {
            return stubs.around(pjp);
        }
    }

    /** 処理の途中で止める。 */
    static class Gate {

        final CountDownLatch entered = new CountDownLatch(1);

        final CountDownLatch opened = new CountDownLatch(1);

        void pass() throws InterruptedException {
            entered.countDown();
            if (!opened.await(1, TimeUnit.MINUTES)) {
                throw new IllegalStateException("開きません");
            }
        }
    }

    @Bean
    Items items() {
        return new Items();
    }

    @Bean
    ItemService itemService(Items items) {
        return new ItemService(items);
    }

    /** Spring Security と同じ順序で動き、コントローラに届く前に応答を決めるフィルタ。 */
    @Bean
    FilterRegistrationBean<OncePerRequestFilter> denyFilter(ItemService service) {
        FilterRegistrationBean<OncePerRequestFilter> registration = new FilterRegistrationBean<>(
                new OncePerRequestFilter() {
                    @Override
                    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response,
                            FilterChain chain) throws ServletException, IOException {
                        if (request.getRequestURI().endsWith("/denied")) {
                            service.describe(403);
                            response.setStatus(403);
                        } else {
                            if (request.getParameter("filtered") != null) {
                                service.authenticate("filter");
                            }
                            chain.doFilter(request, response);
                        }
                    }
                });
        registration.setOrder(-100);
        return registration;
    }

    /** コントローラの前で認証する、アプリのインターセプタ。順序は指定しない。 */
    @Bean
    WebMvcConfigurer authenticationConfigurer(ItemService service) {
        return new WebMvcConfigurer() {

            @Override
            public void addInterceptors(InterceptorRegistry registry) {
                registry.addInterceptor(new HandlerInterceptor() {

                    @Override
                    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) {
                        if (request.getParameter("intercepted") != null) {
                            service.authenticate("interceptor");
                        }
                        return true;
                    }
                });
            }
        };
    }

    @RestController
    static class Endpoints {

        private final ItemService service;

        volatile Gate gate = new Gate();

        Endpoints(ItemService service) {
            this.service = service;
        }

        @GetMapping("/items/{id}")
        String item(@PathVariable int id) {
            return service.load(id);
        }

        @PostMapping("/items")
        String post(@RequestParam int id) {
            return service.load(id);
        }

        @GetMapping("/none")
        String none() {
            return "none";
        }

        @GetMapping("/void")
        void nothing() {
            service.nothing();
        }

        @GetMapping("/void-then-teapot")
        void teapot(HttpServletResponse response) {
            service.nothing();
            response.setStatus(418);
        }

        @GetMapping("/send-error")
        void sendError(HttpServletResponse response) throws IOException {
            service.load(1);
            response.sendError(409);
        }

        /** 別のスレッドで処理し、コンテナのスレッドへ戻って応答を書く。 */
        @GetMapping("/callable")
        Callable<String> callable(@RequestParam int id) {
            service.load(1);
            return () -> service.load(id);
        }

        /** 応答を、別のスレッドで直に終える。 */
        @GetMapping("/async-complete")
        void asyncComplete(HttpServletRequest request) {
            service.load(1);
            AsyncContext context = request.startAsync();
            context.start(() -> {
                ((HttpServletResponse) context.getResponse()).setStatus(202);
                context.complete();
            });
        }

        @GetMapping("/gate")
        String gate() throws InterruptedException {
            service.load(1);
            gate.pass();
            return service.load(2);
        }

        @GetMapping("/many")
        List<String> many(@RequestParam int count) {
            for (int i = 0; i < count; i++) {
                service.nothing();
            }
            return List.of();
        }
    }

    /** エラー画面も業務の Bean を使い、ステータスを変えることがある。 */
    @RestController
    static class Errors implements ErrorController {

        private final ItemService service;

        Errors(ItemService service) {
            this.service = service;
        }

        @RequestMapping("/error")
        String error(HttpServletRequest request, HttpServletResponse response) {
            int status = (Integer) request.getAttribute(RequestDispatcher.ERROR_STATUS_CODE);
            if (status == 409 || status == 500) {
                response.setStatus(status + 1);
            }
            return service.describe(status);
        }
    }
}
