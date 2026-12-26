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

package cherry.sidedoor.value;

import java.io.Serializable;
import java.lang.reflect.Proxy;
import java.util.stream.Stream;

/** 要約に使う、クラスの短い名前。 */
final class TypeNames {

    /** Spring の CGLIB や Javassist が作るクラスの名前に入る。 */
    private static final String GENERATED = "$$";

    /** Hibernate が作る、遅延読込み用のプロキシの名前に入る。 */
    private static final String HIBERNATE_PROXY = "$HibernateProxy";

    /** Hibernate が、関連のコレクションに使うクラスのパッケージ。 */
    private static final String HIBERNATE_COLLECTION = "org.hibernate.collection.";

    private TypeNames() {
    }

    /** 単純名。プロキシとラムダ式は、元のクラスやインタフェースの名前に、そうと分かる語を添える。 */
    static String of(Class<?> type) {
        if (isProxy(type)) {
            return original(type) + "(プロキシ)";
        }
        return type.isHidden() ? original(type) + "(ラムダ式)" : simple(type);
    }

    /** 項目を読んでも意味のないものか。プロキシの項目は、元のオブジェクトの値を持たない。 */
    static boolean isOpaque(Class<?> type) {
        return isProxy(type) || type.isHidden();
    }

    /** 遅延読込みの関連など、まだ読み込んでいないかもしれないものか。 */
    static boolean isLazy(Class<?> type) {
        return isOpaque(type) || type.getName().startsWith(HIBERNATE_COLLECTION);
    }

    private static boolean isProxy(Class<?> type) {
        return Proxy.isProxyClass(type) || type.getName().contains(HIBERNATE_PROXY)
                || (!type.isHidden() && type.getName().contains(GENERATED));
    }

    private static String original(Class<?> type) {
        Class<?> superclass = type.getSuperclass();
        if (superclass != null && superclass != Object.class && superclass != Proxy.class) {
            return simple(superclass);
        }
        return Stream.of(type.getInterfaces()).filter(each -> each != Serializable.class).findFirst()
                .map(TypeNames::simple).orElseGet(() -> simple(type));
    }

    private static String simple(Class<?> type) {
        String name = "";
        try {
            name = type.getSimpleName();
        } catch (LinkageError | InternalError e) {
            // 外側のクラスがないか、名前の付け方が Java と違う。下で、完全な名前から作る。
        }
        // 匿名クラスの単純名も空になる。
        return name.isEmpty() ? type.getName().substring(type.getName().lastIndexOf('.') + 1) : name;
    }
}
