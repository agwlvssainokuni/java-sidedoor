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

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/** クラスの継承関係。 */
public final class TypeHierarchy {

    private TypeHierarchy() {
    }

    /**
     * 型を近い順に並べる。
     *
     * @param additionalInterfaces 型が実装していなくても、末尾のインタフェースに加えるもの
     * @return 自身、スーパークラス({@code Object} を除く)、インタフェース(サブインタフェースが先)
     */
    public static List<Class<?>> of(Class<?> type, Class<?>... additionalInterfaces) {
        List<Class<?>> types = new ArrayList<>();
        types.add(type);
        Set<Class<?>> interfaces = new LinkedHashSet<>();
        collectInterfaces(type.getInterfaces(), interfaces);
        for (Class<?> c = type.getSuperclass(); c != null && c != Object.class; c = c.getSuperclass()) {
            types.add(c);
            collectInterfaces(c.getInterfaces(), interfaces);
        }
        collectInterfaces(additionalInterfaces, interfaces);

        List<Class<?>> sorted = new ArrayList<>();
        for (Class<?> each : interfaces) {
            int index = 0;
            while (index < sorted.size() && !sorted.get(index).isAssignableFrom(each)) {
                index++;
            }
            sorted.add(index, each);
        }
        sorted.remove(type);
        types.addAll(sorted);
        return types;
    }

    private static void collectInterfaces(Class<?>[] interfaces, Set<Class<?>> collected) {
        for (Class<?> each : interfaces) {
            if (collected.add(each)) {
                collectInterfaces(each.getInterfaces(), collected);
            }
        }
    }
}
