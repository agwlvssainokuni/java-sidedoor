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
