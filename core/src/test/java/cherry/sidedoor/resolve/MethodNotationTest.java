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

import java.lang.reflect.Method;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Supplier;
import java.util.stream.Stream;

import org.jspecify.annotations.Nullable;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/** 戻り値の実際の型の表記。 */
class MethodNotationTest {

    record Item(String code) {
    }

    interface Repository<T, ID> {

        T one();

        T[] array();

        Optional<T> optional();

        List<Optional<T>> nested();

        Map<ID, List<T>> map();

        <S extends T> S same(S entity);

        <S extends T> List<S> sameAll(List<S> entities);

        <R> R anything(Supplier<R> supplier);

        <R> List<R> anythings();

        <C extends Comparable<C>> C largest(List<C> values);

        <C extends Comparable<C>> List<C> sorted(List<C> values);

        Class<? extends T> upper();

        Supplier<? super T> lower();

        List<?> wildcard();

        Map<String, ?> half();

        @SuppressWarnings("rawtypes")
        List raw();

        List<String>[] arrayOfLists();

        String plain();

        int primitive();

        void nothing();
    }

    interface ItemRepository extends Repository<Item, Long> {
    }

    /** 型引数が、さらに総称型である。 */
    interface ListRepository extends Repository<List<Item>, String> {
    }

    private static @Nullable String actual(String name, Class<?> type) {
        Method method = Stream.of(Repository.class.getMethods()).filter(each -> each.getName().equals(name)).findAny()
                .orElseThrow();
        return MethodNotation.actualReturnType(method, type);
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', textBlock = """
            one          | Item
            array        | Item[]
            optional     | Optional<Item>
            nested       | List<Optional<Item>>
            map          | Map<Long,List<Item>>
            same         | Item
            sameAll      | List<Item>
            upper        | Class<Item>
            lower        | Supplier<Item>
            half         | Map<String,?>
            arrayOfLists | List<String>[]
            """)
    void 指定したクラスで型変数を解決し単純名で表す(String name, String expected) {
        assertThat(actual(name, ItemRepository.class)).isEqualTo(expected);
    }

    @ParameterizedTest
    @CsvSource({ "one, List<Item>", "optional, Optional<List<Item>>" })
    void 型引数が総称型でもその中まで表す(String name, String expected) {
        assertThat(actual(name, ListRepository.class)).isEqualTo(expected);
    }

    /** {@code C extends Comparable<C>} は、書き下すと終わらない。 */
    @ParameterizedTest
    @CsvSource({ "sorted, List<Comparable>" })
    void 循環する型変数は一度だけ書く(String name, String expected) {
        assertThat(actual(name, ItemRepository.class)).isEqualTo(expected);
    }

    @ParameterizedTest
    @CsvSource({ "anything", "anythings", "largest", "wildcard", "raw", "plain", "primitive", "nothing" })
    void 消去した型より分かることが増えなければnull(String name) {
        assertThat(actual(name, ItemRepository.class)).isNull();
    }

    /** 総称型の宣言そのものを指定したとき。 */
    @ParameterizedTest
    @CsvSource(nullValues = "-", value = { "one, -", "array, -", "optional, -", "nested, List<Optional>", "map, 'Map<?,List>'",
            "same, -", "sameAll, -", "upper, -" })
    void 型変数を解決できなければ分かる分だけにする(String name, @Nullable String expected) {
        assertThat(actual(name, Repository.class)).isEqualTo(expected);
    }
}
