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

package cherry.sidedoor.console;

import jakarta.servlet.DispatcherType;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.Ordered;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.core.authority.AuthorityUtils;
import org.springframework.security.core.userdetails.User;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;

@Configuration(proxyBeanMethods = false)
class SecurityConfig {

    @Bean
    FilterRegistrationBean<SecurityHeadersFilter> securityHeadersFilter() {
        var registration = new FilterRegistrationBean<>(new SecurityHeadersFilter());
        registration.setDispatcherTypes(EnumSet.of(DispatcherType.REQUEST, DispatcherType.ERROR));
        registration.setOrder(Ordered.HIGHEST_PRECEDENCE);
        return registration;
    }

    @Bean
    PasswordEncoder passwordEncoder() {
        return new ConsolePasswordEncoder();
    }

    /**
     * 0件でも必ず Bean を作る。作らないと Spring Boot が起動のたびに利用者を自動生成し、
     * パスワードをログへ出す。名前は大文字小文字を区別する。
     */
    @Bean
    UserDetailsService userDetailsService(ConsoleProperties properties) {
        Map<String, ConsoleProperties.User> users = new LinkedHashMap<>();
        for (ConsoleProperties.User u : properties.users()) {
            users.put(u.username(), u);
        }
        return username -> {
            ConsoleProperties.User u = users.get(username);
            if (u == null) {
                throw new UsernameNotFoundException("unknown user");
            }
            // 認証後に資格情報が消去されるため、毎回新しく作る。
            return User.withUsername(u.username()).password(u.password())
                    .authorities(AuthorityUtils.NO_AUTHORITIES).build();
        };
    }

    @Bean
    SecurityFilterChain securityFilterChain(HttpSecurity http, ConsoleProperties properties) throws Exception {
        http
                // CSRF 対策を外す理由: 認証は Basic でブラウザが自動で付けるが、中継先は
                // application/json を必須とし(中継側でも 415 にする)、CORS も許可しないため、
                // 他サイトのフォームやプリフライトなしの要求から副作用を起こせない。
                .csrf(AbstractHttpConfigurer::disable)
                .cors(AbstractHttpConfigurer::disable)
                .sessionManagement(s -> s.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .formLogin(AbstractHttpConfigurer::disable)
                .logout(AbstractHttpConfigurer::disable)
                .requestCache(AbstractHttpConfigurer::disable)
                // ヘッダは SecurityHeadersFilter が付ける。
                .headers(AbstractHttpConfigurer::disable)
                .httpBasic(b -> b.realmName("sidedoor webconsole"));
        if (properties.users().isEmpty()) {
            http.authorizeHttpRequests(a -> a.anyRequest().permitAll());
        } else {
            // エラー画面への内部転送(ERROR)では認証情報が失われ、404 などが 401 に化ける。
            // 転送は元の要求が認証を通った後でしか起きず、/error への直接の要求は REQUEST なので保護される。
            http.authorizeHttpRequests(a -> a
                    .dispatcherTypeMatchers(DispatcherType.ERROR).permitAll()
                    .anyRequest().authenticated());
        }
        return http.build();
    }
}
