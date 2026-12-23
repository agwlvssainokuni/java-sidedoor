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

import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import org.jspecify.annotations.Nullable;
import org.springframework.boot.SpringBootConfiguration;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.core.MethodParameter;
import org.springframework.http.MediaType;
import org.springframework.http.converter.HttpMessageConverter;
import org.springframework.http.converter.StringHttpMessageConverter;
import org.springframework.http.converter.HttpMessageConverters;
import org.springframework.http.server.ServerHttpRequest;
import org.springframework.http.server.ServerHttpResponse;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.context.annotation.RequestScope;
import org.springframework.web.servlet.HandlerInterceptor;
import org.springframework.web.servlet.config.annotation.ApiVersionConfigurer;
import org.springframework.web.servlet.config.annotation.CorsRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;
import org.springframework.web.servlet.handler.MappedInterceptor;
import org.springframework.web.servlet.mvc.method.annotation.ResponseBodyAdvice;

import tools.jackson.databind.PropertyNamingStrategies;
import tools.jackson.databind.json.JsonMapper;

/** API に影響しうる設定を持つ対象アプリ。 */
@SpringBootConfiguration
@EnableAutoConfiguration
@Import({ TargetApplication.Advice.class, TargetApplication.AppController.class })
class TargetApplication {

    @Bean
    TargetService targetService() {
        return new TargetService();
    }

    @Bean
    @RequestScope
    TargetService.PerRequest perRequest(HttpServletRequest request) {
        return new TargetService.PerRequest(request);
    }

    @Bean
    JsonMapper applicationJsonMapper() {
        return JsonMapper.builder().propertyNamingStrategy(PropertyNamingStrategies.SNAKE_CASE).build();
    }

    @Bean
    WebMvcConfigurer applicationConfigurer() {
        return new WebMvcConfigurer() {
            @Override
            public void configureMessageConverters(HttpMessageConverters.ServerBuilder builder) {
                builder.disableDefaults().withStringConverter(new StringHttpMessageConverter());
            }

            @Override
            public void addCorsMappings(CorsRegistry registry) {
                registry.addMapping("/**").allowedOrigins("*").allowedMethods("*");
            }

            /* バージョンのヘッダを必須にする。 */
            @Override
            public void configureApiVersioning(ApiVersionConfigurer configurer) {
                configurer.useRequestHeader("API-Version").addSupportedVersions("1");
            }
        };
    }

    /** Bean にすると、ほかの構成要素が登録したマッピングにも効く。 */
    @Bean
    MappedInterceptor loginInterceptor() {
        return new MappedInterceptor(new String[] {"/**"}, new HandlerInterceptor() {
            @Override
            public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler)
                    throws IOException {
                if (request.getHeader("X-User") == null) {
                    response.sendRedirect("/login");
                    return false;
                }
                return true;
            }
        });
    }

    @RestController
    static class AppController {

        @GetMapping("/app")
        String app() {
            return "app";
        }

        @GetMapping("/forward")
        void forward(HttpServletRequest request, HttpServletResponse response) throws ServletException, IOException {
            request.getRequestDispatcher("/sidedoor/v1/stubs").forward(request, response);
        }

        @GetMapping("/forward-none")
        void forwardNone(HttpServletRequest request, HttpServletResponse response) throws ServletException, IOException {
            request.getRequestDispatcher("/sidedoor/v1/none").forward(request, response);
        }

        @GetMapping("/forward-method")
        void forwardMethod(HttpServletRequest request, HttpServletResponse response)
                throws ServletException, IOException {
            request.getRequestDispatcher("/sidedoor/v1/invocations").forward(request, response);
        }
    }

    @RestControllerAdvice
    static class Advice implements ResponseBodyAdvice<Object> {

        @ModelAttribute("user")
        String user(@RequestHeader("X-User") String user) {
            return user;
        }

        @ExceptionHandler(Throwable.class)
        String handle(Throwable e) {
            return "handled by application";
        }

        @Override
        public boolean supports(MethodParameter returnType, Class<? extends HttpMessageConverter<?>> converterType) {
            return true;
        }

        @Override
        public @Nullable Object beforeBodyWrite(@Nullable Object body, MethodParameter returnType,
                MediaType selectedContentType, Class<? extends HttpMessageConverter<?>> selectedConverterType,
                ServerHttpRequest request, ServerHttpResponse response) {
            return "wrapped:" + body;
        }
    }
}
