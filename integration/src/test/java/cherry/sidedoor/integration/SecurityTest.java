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

import java.nio.charset.StandardCharsets;
import java.util.Base64;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.TestPropertySource;

import cherry.sidedoor.integration.ApiClient.Response;
import cherry.sidedoor.integration.app.domain.ProductRepository;
import cherry.sidedoor.integration.app.service.OrderService;

/**
 * README に示した形で Spring Security を設定し、共有キーで保護したアプリ。
 *
 * <p>要求を処理するスレッドを1つにして、次の要求へ認証が漏れれば必ず気付けるようにする。
 */
@TestPropertySource(properties = { "sidedoor.api.key=secret", "server.tomcat.threads.max=1",
        "server.tomcat.threads.min-spare=1" })
class SecurityTest extends AppTest {

    private static final String ORDERS = "/api/customers/alice/orders";

    private static final String BASIC = "Basic "
            + Base64.getEncoder().encodeToString("user:password".getBytes(StandardCharsets.UTF_8));

    /** 文書に示した、スクリプトで認証を設定する書き方。 */
    static final String AUTHENTICATE = """
            const Holder = Java.type('org.springframework.security.core.context.SecurityContextHolder');
            const Token = Java.type('org.springframework.security.authentication.UsernamePasswordAuthenticationToken');
            const Authorities = Java.type('org.springframework.security.core.authority.AuthorityUtils');
            const context = Holder.createEmptyContext();
            context.setAuthentication(Token.authenticated('admin', null,
                Authorities.createAuthorityList('ROLE_ADMIN')));
            Holder.setContext(context);
            []
            """;

    @LocalServerPort
    private int port;

    @Test
    void すべてのHTTPメソッドを使える() {
        assertThat(client.get("/sidedoor/v1/beans").status()).isEqualTo(200);
        assertThat(client.invoke(ProductRepository.class, "count()", null).text("/value")).isEqualTo("3");
        assertThat(client.putStub(ProductRepository.class, "count()", "99").status()).isEqualTo(200);
        assertThat(client.invoke(ProductRepository.class, "count()", null).text("/value")).isEqualTo("99");
        assertThat(client.clearStubs().text("/removed")).isEqualTo("1");
    }

    @Test
    void 共有キーがなければAPIが拒否する() {
        ApiClient withoutKey = new ApiClient(port);
        Response post = withoutKey.invoke(ProductRepository.class, "count()", null);
        assertThat(post.status()).isEqualTo(401);
        assertThat(post.text("/code")).isEqualTo("UNAUTHORIZED");
        assertThat(withoutKey.get("/sidedoor/v1/beans").text("/code")).isEqualTo("UNAUTHORIZED");
        // アプリの利用者として認証しても、共有キーの代わりにはならない。
        assertThat(new ApiClient(port, "Authorization", BASIC).get("/sidedoor/v1/beans").text("/code"))
                .isEqualTo("UNAUTHORIZED");
    }

    @ParameterizedTest
    @ValueSource(strings = { ORDERS, "/sidedoorx", "/x/sidedoor/v1/beans", "/" })
    void アプリのほかのパスは保護されたまま(String path) {
        Response response = client.get(path);
        assertThat(response.status()).isEqualTo(401);
        assertThat(response.body()).isEmpty();
    }

    @Test
    void アプリのほかのパスのCSRF保護は効いたまま() {
        ApiClient user = new ApiClient(port, "Authorization", BASIC);
        assertThat(user.get(ORDERS).status()).isEqualTo(200);
        assertThat(user.send("POST", ORDERS, "[{\"productCode\":\"A1\",\"quantity\":1}]").status()).isIn(401, 403);
        assertThat(orders.count()).isEqualTo(2);
    }

    @Test
    void 認可のないメソッドの呼出しは例外として返る() {
        Response response = client.invoke(OrderService.class, "cancelAll", null);
        assertThat(response.status()).isEqualTo(200);
        assertThat(response.text("/outcome")).isEqualTo("THREW");
        assertThat(response.text("/exception/type"))
                .isEqualTo("org.springframework.security.authorization.AuthorizationDeniedException");
        assertThat(orders.count()).isEqualTo(2);
    }

    @Test
    void 引数のスクリプトで設定した認証はその呼出しだけに効く() {
        assertThat(client.invoke(OrderService.class, "cancelAll", AUTHENTICATE).text("/value")).isEqualTo("2");
        assertThat(client.invoke(OrderService.class, "cancelAll", null).text("/outcome")).isEqualTo("THREW");
        assertThat(client.get(ORDERS).status()).isEqualTo(401);
    }

    /** エラー画面への転送を使わないので、認可で 401 に変わらず、API のエラーとして返る。 */
    @Test
    void 未定義のパスと許可しないHTTPメソッドはAPIのエラーになる() {
        for (String path : new String[] { "/sidedoor", "/sidedoor/v1/none", "/sidedoor/v1/stubs/" }) {
            Response response = client.get(path);
            assertThat(response.status()).as(path).isEqualTo(404);
            assertThat(response.text("/code")).as(path).isEqualTo("PATH_NOT_FOUND");
        }
        Response response = client.get("/sidedoor/v1/invocations");
        assertThat(response.status()).isEqualTo(405);
        assertThat(response.text("/code")).isEqualTo("HTTP_METHOD_NOT_ALLOWED");
        assertThat(response.headers().get("Allow")).containsExactly("POST");
        // 共有キーがなければ、どちらも 401 になる。
        ApiClient withoutKey = new ApiClient(port);
        assertThat(withoutKey.get("/sidedoor/v1/none").text("/code")).isEqualTo("UNAUTHORIZED");
        assertThat(withoutKey.get("/sidedoor/v1/invocations").text("/code")).isEqualTo("UNAUTHORIZED");
    }
}
