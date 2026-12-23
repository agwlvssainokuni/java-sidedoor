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

package cherry.sidedoor.cli;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

class SettingsTest {

    private static Settings resolve(String url, String basic, List<String> headers, Map<String, String> env) {
        return Settings.resolve(url, basic, headers, null, env::get);
    }

    @Test
    void urlの優先順位は引数_環境変数_既定() {
        assertThat(resolve(null, null, List.of(), Map.of()).baseUrl()).isEqualTo("http://localhost:8080");
        assertThat(resolve(null, null, List.of(), Map.of("SIDEDOOR_URL", "http://a:1")).baseUrl()).isEqualTo("http://a:1");
        assertThat(resolve("http://b:2", null, List.of(), Map.of("SIDEDOOR_URL", "http://a:1")).baseUrl())
                .isEqualTo("http://b:2");
        assertThat(resolve(null, null, List.of(), Map.of("SIDEDOOR_URL", "  ")).baseUrl()).isEqualTo("http://localhost:8080");
    }

    @Test
    void urlの末尾スラッシュを除き_コンテキストパスを保つ() {
        assertThat(resolve("http://h:1/", null, List.of(), Map.of()).baseUrl()).isEqualTo("http://h:1");
        assertThat(resolve("https://h/app//", null, List.of(), Map.of()).baseUrl()).isEqualTo("https://h/app");
        assertThat(resolve("HTTP://h/a/b", null, List.of(), Map.of()).baseUrl()).isEqualTo("http://h/a/b");
    }

    @Test
    void 不正なurlは引数エラー() {
        for (String bad : List.of("ftp://h", "localhost:8080", "http://", "http://h?x=1", "http://u:p@h", "not a url", "")) {
            assertThatThrownBy(() -> resolve(bad, null, List.of(), Map.of()))
                    .as(bad).isInstanceOf(IllegalArgumentException.class);
        }
    }

    @Test
    void basic認証はutf8のbase64() {
        Settings s = resolve(null, "ユーザ:パス", List.of(), Map.of());
        String expected = java.util.Base64.getEncoder()
                .encodeToString("ユーザ:パス".getBytes(java.nio.charset.StandardCharsets.UTF_8));
        assertThat(s.headers()).containsExactly(new Settings.Header("Authorization", "Basic " + expected));
        assertThatThrownBy(() -> resolve(null, "nocolon", List.of(), Map.of())).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void headerは最初のコロンで分け_同名は全部残す() {
        Settings s = resolve(null, null, List.of("X-A:  v:1 ", "X-A: v2", "X-E:"), Map.of());
        assertThat(s.headers()).containsExactly(new Settings.Header("X-A", "v:1"), new Settings.Header("X-A", "v2"),
                new Settings.Header("X-E", ""));
    }

    @Test
    void 不正なheaderは引数エラーで値を出さない() {
        for (String bad : List.of("Authorization Bearer SECRET", ": SECRET", "Host: SECRET", "Bad Name: SECRET",
                "X-A: SECRET\nb", "X-A: SECRETé")) {
            assertThatThrownBy(() -> resolve(null, null, List.of(bad), Map.of()))
                    .as(bad).isInstanceOf(IllegalArgumentException.class)
                    .hasMessageNotContaining("SECRET");
        }
    }

    @Test
    void ascii印字可能文字以外の値は引数エラー() {
        assertThatThrownBy(() -> resolve(null, null, List.of("X-A: ké"), Map.of()))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> resolve(null, null, List.of(), Map.of("SIDEDOOR_API_KEY", "ké")))
                .isInstanceOf(IllegalArgumentException.class).hasMessageNotContaining("ké");
        assertThat(resolve(null, null, List.of("X-A: a\tb c"), Map.of()).headers()).hasSize(1);
    }

    @Test
    void 範囲外のポートは引数エラー() {
        assertThatThrownBy(() -> resolve("http://h:99999", null, List.of(), Map.of()))
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(resolve("http://h:65535", null, List.of(), Map.of()).baseUrl()).isEqualTo("http://h:65535");
    }

    @Test
    void 共有キーは環境変数から既定または指定のヘッダ名で() {
        assertThat(resolve(null, null, List.of(), Map.of("SIDEDOOR_API_KEY", "k")).headers())
                .containsExactly(new Settings.Header("X-Sidedoor-Api-Key", "k"));
        assertThat(resolve(null, null, List.of(), Map.of("SIDEDOOR_API_KEY", "k", "SIDEDOOR_API_HEADER", " X-K ")).headers())
                .containsExactly(new Settings.Header("X-K", "k"));
        assertThat(resolve(null, null, List.of(), Map.of("SIDEDOOR_API_KEY", "")).headers()).isEmpty();
    }

    @Test
    void 空白のみの共有キーは引数エラー() {
        assertThatThrownBy(() -> resolve(null, null, List.of(), Map.of("SIDEDOOR_API_KEY", "  ")))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("SIDEDOOR_API_KEY");
    }

    @Test
    void formatはtextとjsonだけ() {
        assertThat(Settings.resolve(null, null, List.of(), "JSON", k -> null).json()).isTrue();
        assertThatThrownBy(() -> Settings.resolve(null, null, List.of(), "xml", k -> null))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
