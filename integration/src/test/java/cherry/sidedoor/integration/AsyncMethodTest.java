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

import org.junit.jupiter.api.Test;

import cherry.sidedoor.integration.ApiClient.Response;
import cherry.sidedoor.integration.app.service.ExportService;

/** {@code @Async} のメソッドを、呼び出し、差し替える。スタブも、別のスレッドで動く。 */
class AsyncMethodTest extends AppTest {

    private Response export(String name) {
        return client.invoke(ExportService.class, "export", "['" + name + "']");
    }

    private static void assertThrew(Response response, String type, String message) {
        assertThat(response.text("/outcome")).isEqualTo("THREW");
        assertThat(response.text("/exception/type")).isEqualTo(type);
        assertThat(response.text("/exception/message")).contains(message);
    }

    @Test
    void 終わるのを待って値か例外を返す() {
        Response returned = export("alice");
        assertThat(returned.text("/outcome")).isEqualTo("RETURNED");
        assertThat(returned.text("/type")).isEqualTo(ExportService.Export.class.getTypeName());
        assertThat(returned.json().get("value")).hasToString("{\"customer\":\"alice\",\"files\":1}");
        assertThrew(export("none"), "java.lang.IllegalArgumentException", "顧客がいません: none");
    }

    @Test
    void 値だけを書いたスタブで差し替えられる() {
        client.putStub(ExportService.class, "export", "arg0 === 'alice' ? proceed() : ({customer: arg0, files: 9})");
        assertThat(export("none").json().get("value")).hasToString("{\"customer\":\"none\",\"files\":9}");
        assertThat(export("alice").text("/value/files")).isEqualTo("1");
        client.putStub(ExportService.class, "export", "({customer: 'x', files: 'y'})");
        assertThrew(export("alice"), "cherry.sidedoor.stub.StubExecutionException", "値を戻り値の型に変換できません");
    }
}
