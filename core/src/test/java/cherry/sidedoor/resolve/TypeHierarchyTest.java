package cherry.sidedoor.resolve;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class TypeHierarchyTest {

    interface Top {
    }

    interface Middle extends Top {
    }

    interface Other {
    }

    interface Added {
    }

    static class Parent implements Top {
    }

    static class Child extends Parent implements Other, Middle {
    }

    @Test
    void 自身とスーパークラスとインタフェースの順に並べる() {
        assertThat(TypeHierarchy.of(Child.class, Added.class, Top.class))
                .containsExactly(Child.class, Parent.class, Other.class, Middle.class, Top.class, Added.class);
    }

    @Test
    void インタフェースからもたどれる() {
        assertThat(TypeHierarchy.of(Middle.class)).containsExactly(Middle.class, Top.class);
    }
}
