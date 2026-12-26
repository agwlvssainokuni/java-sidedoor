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

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;

import org.aspectj.lang.ProceedingJoinPoint;
import org.aspectj.lang.annotation.Around;
import org.aspectj.lang.annotation.Aspect;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.test.context.TestPropertySource;

import cherry.sidedoor.integration.ApiClient.Response;
import cherry.sidedoor.integration.app.domain.ProductRepository;
import cherry.sidedoor.integration.app.service.OrderService;
import cherry.sidedoor.stub.StubInterception;

/** スタブを登録したメソッドで、認可({@code @PreAuthorize})とトランザクション({@code @Transactional})が動くか。 */
class AdviceOrderTest {

    /** トランザクションの中なら 1、外なら 0 を返すスタブ。 */
    private static final String IN_TRANSACTION = """
            Java.type('org.springframework.transaction.support.TransactionSynchronizationManager')
                .isActualTransactionActive() ? 1 : 0
            """;

    /** 順を指定しない、ユーザガイドの形のアスペクト。認可、トランザクション、スタブの順に動く。 */
    @Nested
    class 順を指定しないとき extends AppTest {

        @Test
        void スタブを登録しても認可が先に動く() {
            client.putStub(OrderService.class, "cancelAll", "99");
            Response response = client.invoke(OrderService.class, "cancelAll", null);
            assertThat(response.text("/exception/type"))
                    .isEqualTo("org.springframework.security.authorization.AuthorizationDeniedException");
        }

        @Test
        void サービスのスタブはトランザクションの中で動く() {
            client.putStub(OrderService.class, "place", IN_TRANSACTION);
            assertThat(client.invoke(OrderService.class, "place", "['x', []]").text("/value")).isEqualTo("1");
        }

        /** リポジトリ自身のトランザクションは、リポジトリのプロキシの中、つまりスタブより内側にある。 */
        @Test
        void リポジトリのスタブはそのリポジトリのトランザクションの外で動く() {
            client.putStub(ProductRepository.class, "count()", IN_TRANSACTION);
            assertThat(client.invoke(ProductRepository.class, "count()", null).text("/value")).isEqualTo("0");
        }
    }

    @Nested
    @Import(FirstStubConfiguration.class)
    @TestPropertySource(properties = "spring.main.allow-bean-definition-overriding=true")
    class 最優先にしたとき extends AppTest {

        @Test
        void 認可もトランザクションも動かない() {
            client.putStub(OrderService.class, "cancelAll", IN_TRANSACTION);
            assertThat(client.invoke(OrderService.class, "cancelAll", null).text("/value")).isEqualTo("0");
        }

        /** この構成のアスペクトは、サービスだけを範囲にしている。 */
        @Test
        void 範囲の外のリポジトリのスタブは効かない見込みと知らせる() {
            assertThat(client.putStub(OrderService.class, "cancelAll", "0").json().has("ineffective")).isFalse();
            for (String method : List.of("findByCode", "findById(Object)", "count()", "require")) {
                assertThat(client.putStub(ProductRepository.class, method, "null").text("/ineffective")).as(method)
                        .contains("アスペクトの範囲に入っていません");
            }
            client.invoke(ProductRepository.class, "count()", null);
            assertThat(client.get("/sidedoor/v1/stubs").json().at("/stubs/0/ineffective").isString()).isTrue();
        }

        @Test
        void 登録がなければ認可が動く() {
            assertThat(client.invoke(OrderService.class, "cancelAll", null).text("/outcome")).isEqualTo("THREW");
        }
    }

    @TestConfiguration
    static class FirstStubConfiguration {

        @Bean
        FirstStubAspect stubAspect(StubInterception stubs) {
            return new FirstStubAspect(stubs);
        }
    }

    @Aspect
    @Order(Ordered.HIGHEST_PRECEDENCE)
    static class FirstStubAspect {

        private final StubInterception stubs;

        FirstStubAspect(StubInterception stubs) {
            this.stubs = stubs;
        }

        @Around("execution(* cherry.sidedoor.integration.app.service..*(..))")
        public Object around(ProceedingJoinPoint pjp) throws Throwable {
            return stubs.around(pjp);
        }
    }
}
