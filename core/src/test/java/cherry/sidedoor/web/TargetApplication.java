package cherry.sidedoor.web;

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
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;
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
    JsonMapper applicationJsonMapper() {
        return JsonMapper.builder().propertyNamingStrategy(PropertyNamingStrategies.SNAKE_CASE).build();
    }

    @Bean
    WebMvcConfigurer onlyStringConverter() {
        return new WebMvcConfigurer() {
            @Override
            public void configureMessageConverters(HttpMessageConverters.ServerBuilder builder) {
                builder.disableDefaults().withStringConverter(new StringHttpMessageConverter());
            }
        };
    }

    @RestController
    static class AppController {

        @GetMapping("/app")
        String app() {
            return "app";
        }
    }

    @RestControllerAdvice
    static class Advice implements ResponseBodyAdvice<Object> {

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
