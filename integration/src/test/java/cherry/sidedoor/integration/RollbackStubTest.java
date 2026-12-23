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
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;
import static org.springframework.security.config.Customizer.withDefaults;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.Base64;
import java.util.HashSet;
import java.util.Set;

import org.hibernate.LazyInitializationException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.core.annotation.Order;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.orm.jpa.EntityManagerHolder;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.test.context.TestPropertySource;
import org.springframework.transaction.UnexpectedRollbackException;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

import cherry.sidedoor.integration.ApiClient.Response;
import cherry.sidedoor.integration.app.domain.Customer;
import cherry.sidedoor.integration.app.domain.CustomerJdbcRepository;
import cherry.sidedoor.integration.app.domain.CustomerRepository;
import cherry.sidedoor.integration.app.domain.Product;
import cherry.sidedoor.integration.app.service.CustomerService;
import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;

/** 元の処理を最後まで動かして更新だけを取り消し、同じ要求を何度でも実行する。 */
class RollbackStubTest {

    private static final String CURRENT_STATUS = """
            const tx = Java.type('org.springframework.transaction.interceptor.TransactionAspectSupport').currentTransactionStatus()
            """;

    /** 文書に示した、更新を取り消す書き方。 */
    private static final String ROLLBACK = "const result = proceed()\n" + CURRENT_STATUS + """
            tx.flush()
            tx.setRollbackOnly()
            result
            """;

    /** 文書に示した、トランザクションの外で動くときの書き方。 */
    private static final String ROLLBACK_WITH_TEMPLATE = """
            const manager = appctx.getBean(Java.type('org.springframework.transaction.PlatformTransactionManager').class)
            const Template = Java.type('org.springframework.transaction.support.TransactionTemplate')
            new Template(manager).execute(tx => {
                const result = proceed()
                tx.flush()
                tx.setRollbackOnly()
                return result
            })
            """;

    /** 失敗した呼出しの、例外の型。 */
    private static String thrown(Response response) {
        assertThat(response.text("/outcome")).as(response.body()).isEqualTo("THREW");
        return response.text("/exception/type");
    }

    @Nested
    @Import(ApiSecurityConfiguration.class)
    class 順を指定しないとき extends AppTest {

        private ApiClient user;

        /** 外側の {@code @Transactional} のメソッドの代わり。 */
        @Autowired
        private TransactionTemplate outer;

        @BeforeEach
        void login(@LocalServerPort int port) {
            user = new ApiClient(port, "Authorization", "Basic "
                    + Base64.getEncoder().encodeToString("user:password".getBytes(StandardCharsets.UTF_8)));
        }

        /** アプリ自身の口から顧客を登録する。 */
        private Response register(String name) {
            return user.send("POST", "/api/customers/" + name, null);
        }

        @Test
        void スタブがなければ2回目は重複キーで失敗する() {
            assertThat(register("bob").status()).isEqualTo(200);
            assertThat(register("bob").status()).isEqualTo(500);
            assertThat(thrown(client.invoke(CustomerService.class, "register", "['bob']")))
                    .isEqualTo(DataIntegrityViolationException.class.getName());
            assertThat(customers.count()).isEqualTo(2);
        }

        /** 採番(シーケンス)は戻らないので、識別子は毎回変わる。 */
        @Test
        void 更新を取り消せば同じ要求が何度でも成功する() {
            client.putStub(CustomerService.class, "register", ROLLBACK);
            Set<Long> ids = new HashSet<>();
            for (int i = 0; i < 3; i++) {
                Response response = register("bob");
                assertThat(response.status()).isEqualTo(200);
                assertThat(response.text("/name")).isEqualTo("bob");
                ids.add(response.json().get("id").longValue());
                assertThat(customers.findByName("bob")).isEmpty();
            }
            assertThat(ids).hasSize(3);
            assertThat(customers.count()).isEqualTo(1);

            client.clearStubs();
            assertThat(register("bob").status()).isEqualTo(200);
            assertThat(customers.findByName("bob")).isPresent();
        }

        /** 識別子をシーケンスで採番するので、Hibernate は insert を確定の直前まで送らない。 */
        @Test
        void flushを書かなければSQLが送られない() {
            client.putStub(CustomerService.class, "register", ROLLBACK);
            assertThat(register("alice").status()).isEqualTo(500);
            assertThat(thrown(client.invoke(CustomerService.class, "register", "['alice']")))
                    .isEqualTo(DataIntegrityViolationException.class.getName());

            client.putStub(CustomerService.class, "register", ROLLBACK.replace("tx.flush()\n", ""));
            assertThat(register("alice").status()).isEqualTo(200);
        }

        @Test
        void 外側にトランザクションがあると外側の確定に失敗する(@Autowired CustomerService service) {
            client.putStub(CustomerService.class, "register", ROLLBACK);
            assertThatExceptionOfType(UnexpectedRollbackException.class)
                    .isThrownBy(() -> outer.executeWithoutResult(status -> {
                        products.save(new Product("C1", "cherry", BigDecimal.ONE));
                        assertThat(service.register("bob").name()).isEqualTo("bob");
                    }));
            assertThat(products.findByCode("C1")).isEmpty();
            assertThat(customers.findByName("bob")).isEmpty();
        }

        /** 文書に示した、例外を成功とみなす書き方。 */
        @Test
        void 最も外側で例外を捕まえ更新も取り消せば成功になる() {
            String script = CURRENT_STATUS + """
                    let result
                    try {
                        result = proceed()
                        tx.flush()
                    } catch (e) {
                        if (!(e instanceof Java.type('org.springframework.dao.DataIntegrityViolationException'))) throw e
                        result = {id: 0, name: arg0}
                    }
                    """;
            client.putStub(CustomerService.class, "register", script + "tx.setRollbackOnly()\nresult");
            Response response = register("alice");
            assertThat(response.status()).isEqualTo(200);
            assertThat(response.body()).isEqualTo("{\"id\":0,\"name\":\"alice\"}");

            client.putStub(CustomerService.class, "register", script + "result");
            assertThat(register("alice").status()).as("取り消さないとき").isEqualTo(500);
        }

        /** save の中ではまだ SQL が送られていないので、例外は起きず、外側の確定で起きる。 */
        @Test
        void リポジトリのsaveでは重複キーの例外を捕まえられない() {
            client.putStub(CustomerRepository.class, "save", "try { proceed() } catch (e) { arg0 }");
            assertThatExceptionOfType(DataIntegrityViolationException.class).isThrownBy(() -> outer
                    .executeWithoutResult(status -> customers.save(new Customer("alice", LocalDate.EPOCH))));
        }

        /** リポジトリ自身のトランザクション処理が、外側のトランザクションに取消しの印を付ける。 */
        @Test
        void リポジトリの例外を捕まえても外側のトランザクションは確定できない() {
            client.putStub(CustomerRepository.class, "saveAndFlush", "try { proceed() } catch (e) { arg0 }");
            assertThatExceptionOfType(UnexpectedRollbackException.class)
                    .isThrownBy(() -> outer.executeWithoutResult(status -> {
                        Customer alice = new Customer("alice", LocalDate.EPOCH);
                        assertThat(customers.saveAndFlush(alice)).isSameAs(alice);
                        assertThat(status.isRollbackOnly()).isTrue();
                    }));
        }

        @Test
        void 自身のトランザクションを持たないDAOの例外を捕まえれば外側を確定できる(@Autowired CustomerJdbcRepository dao) {
            client.putStub(CustomerJdbcRepository.class, "insert", """
                    try {
                        proceed()
                    } catch (e) {
                        if (!(e instanceof Java.type('org.springframework.dao.DuplicateKeyException'))) throw e
                        1
                    }
                    """);
            outer.executeWithoutResult(status -> {
                products.save(new Product("C1", "cherry", BigDecimal.ONE));
                assertThat(dao.insert("alice", LocalDate.EPOCH)).isEqualTo(1);
            });
            assertThat(products.findByCode("C1")).isPresent();
            assertThat(customers.count()).isEqualTo(1);
        }

        /**
         * 要求の間 EntityManager を開いたままにする設定({@code spring.jpa.open-in-view})では、ふだんはトランザクションの後でも
         * 遅延読込みができる。取り消すと、エンティティが EntityManager から切り離される。
         */
        @Test
        void 取り消した後は遅延読込みができない(@Autowired EntityManagerFactory factory) {
            try (EntityManager entityManager = factory.createEntityManager()) {
                TransactionSynchronizationManager.bindResource(factory, new EntityManagerHolder(entityManager));
                client.putStub(CustomerRepository.class, "findByName",
                        ROLLBACK_WITH_TEMPLATE.replace("tx.setRollbackOnly()", ""));
                assertThat(customers.findByName("alice").orElseThrow().getOrders()).as("取り消さないとき").hasSize(2);
                entityManager.clear();

                client.putStub(CustomerRepository.class, "findByName", ROLLBACK_WITH_TEMPLATE);
                Customer alice = customers.findByName("alice").orElseThrow();
                assertThatExceptionOfType(LazyInitializationException.class).isThrownBy(() -> alice.getOrders().size());
            } finally {
                TransactionSynchronizationManager.unbindResource(factory);
            }
        }
    }

    /** スタブが、トランザクションの外(開始の前)で動く構成。 */
    @Nested
    @Import(AdviceOrderTest.FirstStubConfiguration.class)
    @TestPropertySource(properties = "spring.main.allow-bean-definition-overriding=true")
    class 最優先にしたとき extends AppTest {

        private static final String NO_TRANSACTION = "org.springframework.transaction.NoTransactionException";

        @Test
        void 更新が確定した後に例外になる() {
            client.putStub(CustomerService.class, "register", ROLLBACK);
            assertThat(thrown(client.invoke(CustomerService.class, "register", "['bob']"))).isEqualTo(NO_TRANSACTION);
            assertThat(customers.findByName("bob")).isPresent();
        }

        @Test
        void トランザクションの状態を先に得れば元の処理の前に例外になる() {
            client.putStub(CustomerService.class, "register",
                    CURRENT_STATUS + ROLLBACK.replace(CURRENT_STATUS, ""));
            assertThat(thrown(client.invoke(CustomerService.class, "register", "['bob']"))).isEqualTo(NO_TRANSACTION);
            assertThat(customers.findByName("bob")).isEmpty();
        }

        @Test
        void TransactionTemplateで囲めば更新を取り消せる() {
            client.putStub(CustomerService.class, "register", ROLLBACK_WITH_TEMPLATE);
            for (int i = 0; i < 2; i++) {
                assertThat(client.invoke(CustomerService.class, "register", "['bob']").text("/value/name"))
                        .isEqualTo("bob");
                assertThat(customers.findByName("bob")).isEmpty();
            }
            assertThat(thrown(client.invoke(CustomerService.class, "register", "['alice']")))
                    .isEqualTo(DataIntegrityViolationException.class.getName());
        }
    }

    /** アプリ自身の口へ、トークンなしで POST を送れるよう、CSRF 保護を外す。 */
    @TestConfiguration
    static class ApiSecurityConfiguration {

        @Bean
        @Order(1)
        SecurityFilterChain apiSecurityFilterChain(HttpSecurity http) {
            return http
                    .securityMatcher("/api/**")
                    .authorizeHttpRequests(authorize -> authorize.anyRequest().authenticated())
                    .csrf(csrf -> csrf.disable())
                    .httpBasic(withDefaults())
                    .build();
        }
    }
}
