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
