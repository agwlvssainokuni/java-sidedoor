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

package cherry.sidedoor.resolve;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;

import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import cherry.sidedoor.ErrorCode;
import cherry.sidedoor.SidedoorException;

class ClassResolverTest {

    private final ClassResolver resolver = new ClassResolver(getClass().getClassLoader());

    @Test
    void 完全修飾名からクラスを得る() {
        assertThat(resolver.resolve(getClass().getName())).isSameAs(getClass());
        assertThat(resolver.resolve("java.util.Map$Entry")).isSameAs(Map.Entry.class);
        assertThat(resolver.resolve(" java.util.Map.Entry ")).isSameAs(Map.Entry.class);
    }

    @ParameterizedTest
    // 最後は、大文字と小文字を区別しないファイルシステムで NoClassDefFoundError になる例。
    @ValueSource(strings = { "no.such.Type", "int", "java.lang.String[]", "a b", "cherry.sidedoor.resolve.classresolver" })
    void 見つからなければCLASS_NOT_FOUNDになる(String className) {
        assertThatExceptionOfType(SidedoorException.class).isThrownBy(() -> resolver.resolve(className))
                .satisfies(e -> assertThat(e.code()).isEqualTo(ErrorCode.CLASS_NOT_FOUND));
    }
}
