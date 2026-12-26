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

package cherry.sidedoor.generate;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Arrays;
import java.util.List;
import java.util.stream.Stream;

import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.context.support.StaticApplicationContext;

import cherry.sidedoor.resolve.ClassResolver;
import cherry.sidedoor.script.ScriptEvaluator;
import cherry.sidedoor.stub.StubRegistry;
import cherry.sidedoor.value.ValueSnapshot;

/** 記録から作るスタブの名前。 */
class StubNamesTest {

    static class Target {

        void run() {
        }
    }

    private static String name(@Nullable Object... values) {
        return names(Arrays.asList(values));
    }

    private static String names(List<?>... sets) {
        return StubNames.of(Stream.of(sets).map(values -> values.stream().map(ValueSnapshot::of).toList()).toList());
    }

    @Test
    void 条件に使う値をつなげる() {
        assertThat(name("A-001", new BigDecimal("800.00"))).isEqualTo("A-001,800.00");
        assertThat(name("a@example.com", null, 1L, LocalDate.of(2026, 1, 2))).isEqualTo("a@example.com,null,1,2026-01-02");
        assertThat(name("注文 1")).isEqualTo("注文 1");
    }

    /** 違う値が同じ名前になると、先に登録した分を消してしまう。 */
    @Test
    void 直したり切ったりしたら印を付けて違う値と区別する() {
        assertThat(name("a/b")).matches("a_b~[0-9a-f]{6}").isEqualTo(name("a/b")).isNotEqualTo(name("a:b"));
        assertThat(name("x".repeat(41))).matches("x{40}~[0-9a-f]{6}").isNotEqualTo(name("x".repeat(42)));
        assertThat(name("x".repeat(40))).isEqualTo("x".repeat(40));
        assertThat(name("a ")).matches("a~[0-9a-f]{6}").isNotEqualTo(name("a"));
        assertThat(name("")).as("名前なしにしない").matches("~[0-9a-f]{6}");
        // 絵文字などの途中では切らない。
        assertThat(name("😀".repeat(41))).startsWith("😀".repeat(40) + "~");
    }

    @Test
    void 引数の組が2つ以上あればすべてをつなぎ長ければ切って印を付ける() {
        assertThat(names(List.of("P1", 1), List.of("P2", 3))).isEqualTo("P1,1;P2,3");
        String many = names(List.of("A".repeat(30)), List.of("B".repeat(30)));
        assertThat(many).matches("A{30};B{9}~[0-9a-f]{6}")
                .isNotEqualTo(names(List.of("A".repeat(30)), List.of("B".repeat(31))));
    }

    @ParameterizedTest
    @ValueSource(strings = { "", " ", ".", "..", "a.", "\u3000", "a\nb", "\u2028", "\uFFFD", "\\/:*?\"<>|", "https://example.com/?a=1", "😀" })
    void どの値でもスタブの名前に使える(String value) {
        StubRegistry registry = new StubRegistry(new ClassResolver(getClass().getClassLoader()),
                new ScriptEvaluator(new StaticApplicationContext(), getClass().getClassLoader()));
        for (String name : new String[] { name(value), name(value, value), name(value + "x".repeat(200)),
                names(List.of(value), List.of(value)) }) {
            assertThat(name).isNotEmpty();
            assertThat(registry.register(Target.class.getName(), "run", name, "1").name()).isEqualTo(name);
        }
    }
}
