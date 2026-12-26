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

import java.io.IOException;
import java.io.InputStream;
import java.lang.reflect.Method;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import cherry.sidedoor.ErrorCode;
import cherry.sidedoor.SidedoorException;
import cherry.sidedoor.resolve.sub.PackagePrivateParent;
import cherry.sidedoor.resolve.sub.PublicChild;
import cherry.sidedoor.resolve.sub.PublicConverter;
import cherry.sidedoor.resolve.sub.PublicIntNumber;

class MethodResolverTest {

    @SuppressWarnings("unused")
    static class Overloads {

        static class Inner {
        }

        void single(Integer a) {
        }

        void overload() {
        }

        void overload(int a) {
        }

        void overload(Integer a) {
        }

        void overload(String... a) {
        }

        void overload(Map.Entry<String, String> a, Inner b) {
        }

        void date(java.util.Date a) {
        }

        void date(java.sql.Timestamp a) {
        }

        void date(java.security.Timestamp a) {
        }

        private void privateMethod() {
        }

        void packagePrivateMethod() {
        }

        static void staticMethod() {
        }

        Runnable lambda() {
            return () -> {
            };
        }

        @Override
        public String toString() {
            return "";
        }
    }

    static class Child extends Overloads {

        @Override
        void single(Integer a) {
        }

        void own() {
        }
    }

    interface Repository<T> {

        T find(T key);

        void save(T[] entities);

        default void inherited() {
        }

        static void interfaceStatic() {
        }
    }

    interface StringRepository extends Repository<String> {

        @Override
        String find(String key);
    }

    abstract static class AbstractStringRepository implements StringRepository {
    }

    static class StringRepositoryImpl implements Repository<String> {

        @Override
        public String find(String key) {
            return key;
        }

        @Override
        public void save(String[] entities) {
        }
    }

    /** 総称型でない親のメソッドで、インタフェースのメソッドを実装する。 */
    static class FindString {

        public String find(String key) {
            return key;
        }
    }

    abstract static class InheritingImplementation extends FindString implements Repository<String> {
    }

    static class GenericBase<T> {

        void accept(T value) {
        }

        void accept(Integer value) {
        }
    }

    static class StringChild extends GenericBase<String> {
    }

    static class GenericRepository<T, ID> {

        void find(ID id) {
        }

        void saveAll(T[] entities) {
        }

        <S extends T> S save(S entity) {
            return entity;
        }

        void both(T entity, ID id) {
        }

        void mixed(T entity, String note) {
        }
    }

    static class LongRepository extends GenericRepository<Overloads.Inner, Long> {
    }

    interface BoundedRepository<T extends Number> {

        void put(T value);
    }

    interface LongBoundedRepository extends BoundedRepository<Long> {
    }

    interface Picker<T> {

        void pick(T value);
    }

    interface StringPicker {

        void pick(String value);
    }

    /** 消去した型の {@code pick(Object)} と {@code pick(String)} が、実際の型ではどちらも String になる。 */
    interface PreferredPicker extends Picker<String>, StringPicker {
    }

    interface PlainSame<T> {

        void same(T value);
    }

    interface NumberSame<N extends Number> {

        void same(N value);
    }

    /** 消去した型の {@code same(Object)} と {@code same(Number)} が、実際の型ではどちらも Long になる。 */
    interface LongSame extends PlainSame<Long>, NumberSame<Long> {
    }

    static class Echo<T> {

        public T echo(T value) {
            return value;
        }
    }

    interface StringEcho {

        String echo(String value);
    }

    /** コンパイラは、{@link Echo#echo} を呼ぶだけの {@code echo(String)} を、このクラスに作る。 */
    static class ExposedEcho extends Echo<String> implements StringEcho {
    }

    static class OverloadedEcho extends Echo<String> implements StringEcho {

        public String echo(Integer value) {
            return "";
        }
    }

    static class OverridingEcho<T> extends Echo<T> {

        @Override
        public T echo(T value) {
            return value;
        }
    }

    static class ExposedOverridingEcho extends OverridingEcho<String> implements StringEcho {
    }

    static class ChildOfExposedEcho extends ExposedEcho {

        @Override
        public String echo(String value) {
            return value;
        }
    }

    static class GenericNumber<T> {

        public String number(T value) {
            return value.getClass().getSimpleName();
        }
    }

    interface IntegerNumber {

        String number(Integer value);
    }

    /** 継承した {@code number(Integer)} と、引数が {@code int} であることだけが違うメソッドを宣言する。 */
    static class BoxedByGenericParent extends GenericNumber<Integer> implements IntegerNumber {

        public String number(int value) {
            return "int";
        }
    }

    static class IntegerNumberParent {

        public String number(Integer value) {
            return "Integer";
        }
    }

    interface WiderReturn {

        Object number(Integer value);
    }

    /** 戻り値の型の違いを埋める {@code Object number(Integer)} が、このクラスにできる。 */
    static class WiderReturnNumber extends IntegerNumberParent implements WiderReturn {

        public String number(int value) {
            return "int";
        }
    }

    interface AnyNumber<T> {

        String number(T value);
    }

    static class IntFirst implements AnyNumber<Integer> {

        public String number(int value) {
            return "int";
        }

        @Override
        public String number(Integer value) {
            return "Integer";
        }
    }

    static class IntegerFirst implements AnyNumber<Integer> {

        @Override
        public String number(Integer value) {
            return "Integer";
        }

        public String number(int value) {
            return "int";
        }
    }

    interface Described {

        default String describe(String value) {
            return "default:" + value;
        }
    }

    /** Java のコードから見える {@code describe} は、インタフェースのもの。 */
    static class DescribedChild extends PackagePrivateParent implements Described {
    }

    interface GenericDescribed<T> {

        default String describe(T value) {
            return "default:" + value;
        }
    }

    static class GenericDescribedChild extends PackagePrivateParent implements GenericDescribed<String> {
    }

    /** 親の {@code describe} とは、オーバーライドの関係がない。 */
    static class DescribingChild extends PackagePrivateParent {

        String describe(String value) {
            return "child:" + value;
        }
    }

    static class GenericSaver<T> {

        public String save(T value) {
            return "T";
        }
    }

    /** 型引数を持つメソッドは、持たないメソッドをオーバーライドしない。 */
    static class SaverWithTypeParameter extends GenericSaver<Integer> {

        public <S extends Integer> String save(S value) {
            return "S";
        }
    }

    interface Pairs<K, V> {

        String pair(K key, V value);
    }

    static class GenericPairs<K> {

        public String pair(K key, Integer value) {
            return "Integer";
        }
    }

    interface StringPairs extends Pairs<String, Integer> {

        @Override
        String pair(String key, Integer value);
    }

    static class IntPairs extends GenericPairs<String> implements StringPairs {

        public String pair(String key, int value) {
            return "int";
        }
    }

    interface Tagged<T> {
    }

    static class MissingTag {
    }

    static class TaggedPicker implements Picker<String>, Tagged<MissingTag> {

        @Override
        public void pick(String value) {
        }

        List<MissingTag> tag(List<MissingTag> tags) {
            return tags;
        }
    }

    /** 同じ名前と引数の数のメソッドが2つある。 */
    static class TaggedPickers implements Picker<String>, Tagged<MissingTag> {

        @Override
        public void pick(String value) {
        }

        public void pick(Integer value) {
        }
    }

    /** {@link TaggedPicker} は読み込めるが、{@link MissingTag} は見つからないクラスローダー。 */
    static class MissingTagClassLoader extends ClassLoader {

        MissingTagClassLoader() {
            super(MissingTagClassLoader.class.getClassLoader());
        }

        @Override
        protected Class<?> loadClass(String name, boolean resolve) throws ClassNotFoundException {
            if (name.equals(MissingTag.class.getName())) {
                throw new ClassNotFoundException(name);
            }
            // public でないクラスは、同じクラスローダーのクラスからしか使えないので、まとめて読み直す。
            if (!name.startsWith(MethodResolverTest.class.getName())) {
                return super.loadClass(name, resolve);
            }
            Class<?> loaded = findLoadedClass(name);
            if (loaded != null) {
                return loaded;
            }
            try (InputStream in = getResourceAsStream(name.replace('.', '/') + ".class")) {
                byte[] bytes = Objects.requireNonNull(in).readAllBytes();
                return defineClass(name, bytes, 0, bytes.length);
            } catch (IOException e) {
                throw new ClassNotFoundException(name, e);
            }
        }
    }

    private static List<String> candidates(Class<?> type) {
        return MethodResolver.candidates(type).stream().map(MethodNotation::canonical).toList();
    }

    @Test
    void 候補はコンパイラが生成したものとObjectのメソッドを含まない() {
        assertThat(candidates(Overloads.class)).containsExactly(
                "date(java.security.Timestamp)",
                "date(java.sql.Timestamp)",
                "date(java.util.Date)",
                "lambda()",
                "overload()",
                "overload(int)",
                "overload(java.lang.Integer)",
                "overload(java.lang.String[])",
                "overload(java.util.Map$Entry,cherry.sidedoor.resolve.MethodResolverTest$Overloads$Inner)",
                "packagePrivateMethod()",
                "privateMethod()",
                "single(java.lang.Integer)",
                "staticMethod()",
                "toString()");
    }

    @Test
    void 継承したメソッドはprivateとオーバーライドされたものを除く() {
        assertThat(candidates(Child.class)).contains("own()", "packagePrivateMethod()", "staticMethod()", "overload()")
                .doesNotContain("privateMethod()").containsOnlyOnce("single(java.lang.Integer)");
        assertThat(MethodResolver.resolve(Child.class, "single").getDeclaringClass()).isEqualTo(Child.class);
        assertThat(MethodResolver.resolve(Child.class, "staticMethod").getDeclaringClass()).isEqualTo(Overloads.class);
    }

    @Test
    void 総称型の親のメソッドは二重に挙がらない() {
        assertThat(candidates(StringRepositoryImpl.class))
                .containsExactly("find(java.lang.String)", "inherited()", "save(java.lang.String[])");
        assertThat(candidates(StringRepository.class))
                .containsExactly("find(java.lang.String)", "inherited()", "save(java.lang.Object[])");
        assertThat(candidates(AbstractStringRepository.class))
                .containsExactly("find(java.lang.String)", "inherited()", "save(java.lang.Object[])");
        assertThat(candidates(InheritingImplementation.class))
                .containsExactly("find(java.lang.String)", "inherited()", "save(java.lang.Object[])");
        assertThat(candidates(StringChild.class))
                .containsExactly("accept(java.lang.Integer)", "accept(java.lang.Object)");
    }

    /** インタフェースの {@code echo(String)} は、動くのが同じメソッドなので、別に挙げない。 */
    @Test
    void 継承した総称型のメソッドを総称型でないインタフェースで公開しても候補になる() {
        assertThat(candidates(ExposedEcho.class)).containsExactly("echo(java.lang.Object)");
        assertThat(candidates(OverloadedEcho.class))
                .containsExactly("echo(java.lang.Integer)", "echo(java.lang.Object)");
        assertThat(candidates(ChildOfExposedEcho.class)).containsExactly("echo(java.lang.String)");

        for (String specification : List.of("echo", "echo(Object)", "echo(String)")) {
            assertThat(MethodResolver.resolve(ExposedEcho.class, specification).getDeclaringClass())
                    .isEqualTo(Echo.class);
            assertThat(MethodResolver.resolve(ExposedOverridingEcho.class, specification).getDeclaringClass())
                    .isEqualTo(OverridingEcho.class);
        }
        assertThat(actual(ExposedEcho.class, "echo")).isEqualTo("echo(String)");
    }

    @Test
    void 継承したメソッドはintとIntegerのように違うだけのメソッドを宣言しても候補になる() {
        assertThat(candidates(BoxedByGenericParent.class))
                .containsExactly("number(int)", "number(java.lang.Object)");
        assertThat(candidates(PublicIntNumber.class)).containsExactly("number(int)", "number(java.lang.Integer)");
        for (Class<?> type : List.of(WiderReturnNumber.class, IntFirst.class, IntegerFirst.class)) {
            assertThat(candidates(type)).containsExactly("number(int)", "number(java.lang.Integer)");
        }

        assertThat(candidates(IntPairs.class))
                .containsExactly("pair(java.lang.Object,java.lang.Integer)", "pair(java.lang.String,int)");

        assertThat(MethodResolver.resolve(BoxedByGenericParent.class, "number(Integer)").getDeclaringClass())
                .isEqualTo(GenericNumber.class);
        assertThat(MethodResolver.resolve(PublicIntNumber.class, "number(Integer)").isBridge()).isFalse();
    }

    @Test
    void 実際の型が同じになる別のメソッドがあっても継承したメソッドは候補になる() {
        assertThat(candidates(PublicConverter.class)).contains("convert(java.lang.Integer)");
        assertThat(candidates(SaverWithTypeParameter.class))
                .containsExactly("save(java.lang.Integer)", "save(java.lang.Object)");
    }

    @Test
    void 別のパッケージの公開していないメソッドは同じ引数型の候補を隠さない() {
        assertThat(candidates(DescribedChild.class)).containsExactly("describe(java.lang.String)", "onlyInParent()");
        assertThat(MethodResolver.resolve(DescribedChild.class, "describe").getDeclaringClass())
                .isEqualTo(Described.class);

        assertThat(candidates(GenericDescribedChild.class))
                .containsExactly("describe(java.lang.Object)", "describe(java.lang.String)", "onlyInParent()");
        assertThat(MethodResolver.resolve(GenericDescribedChild.class, "describe(Object)").getDeclaringClass())
                .isEqualTo(GenericDescribed.class);

        assertThat(candidates(DescribingChild.class)).containsExactly("describe(java.lang.String)", "onlyInParent()");
        assertThat(MethodResolver.resolve(DescribingChild.class, "describe").getDeclaringClass())
                .isEqualTo(DescribingChild.class);
    }

    @Test
    void 型引数のクラスがクラスパスになくても候補を挙げる() throws Exception {
        Class<?> type = new MissingTagClassLoader().loadClass(TaggedPicker.class.getName());
        assertThatExceptionOfType(TypeNotPresentException.class).isThrownBy(type::getGenericInterfaces);
        assertThat(candidates(type)).containsExactly("pick(java.lang.String)", "tag(java.util.List)");
        assertThat(actual(type, "tag")).isNull();
        assertThat(MethodNotation.actualReturnType(MethodResolver.resolve(type, "tag"), type)).isNull();

        // bridge の呼び先が分からないので、インタフェースのメソッドも残る。
        assertThat(candidates(new MissingTagClassLoader().loadClass(TaggedPickers.class.getName())))
                .containsExactly("pick(java.lang.Integer)", "pick(java.lang.Object)", "pick(java.lang.String)");
    }

    @Test
    void インタフェースの静的メソッドは宣言したインタフェースだけの候補になる() {
        assertThat(candidates(Repository.class)).contains("interfaceStatic()");
        assertThat(candidates(StringRepository.class)).doesNotContain("interfaceStatic()");
    }

    @Test
    void publicでない親から継承したメソッドも候補になる() {
        assertThat(candidates(PublicChild.class)).containsExactly("visible()");
        assertThat(MethodResolver.resolve(PublicChild.class, "visible").isBridge()).isFalse();
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', textBlock = """
            single                                | single(java.lang.Integer)
            single(Integer)                       | single(java.lang.Integer)
            overload()                            | overload()
            overload ( int )                      | overload(int)
            overload(Integer)                     | overload(java.lang.Integer)
            overload(java.lang.Integer)           | overload(java.lang.Integer)
            overload(String[])                    | overload(java.lang.String[])
            overload(java.lang.String[])          | overload(java.lang.String[])
            overload(Entry, Inner)                | overload(java.util.Map$Entry,cherry.sidedoor.resolve.MethodResolverTest$Overloads$Inner)
            overload(java.util.Map.Entry,Inner)   | overload(java.util.Map$Entry,cherry.sidedoor.resolve.MethodResolverTest$Overloads$Inner)
            overload(java.util.Map$Entry,Inner)   | overload(java.util.Map$Entry,cherry.sidedoor.resolve.MethodResolverTest$Overloads$Inner)
            date(Date)                            | date(java.util.Date)
            date(java.sql.Timestamp)              | date(java.sql.Timestamp)
            privateMethod                         | privateMethod()
            """)
    void 指定からメソッドを決める(String specification, String expected) {
        Method method = MethodResolver.resolve(Overloads.class, specification);
        assertThat(MethodNotation.canonical(method)).isEqualTo(expected);
    }

    @Test
    void 複数該当すれば候補を付けて失敗する() {
        assertThatExceptionOfType(SidedoorException.class)
                .isThrownBy(() -> MethodResolver.resolve(Overloads.class, "date(Timestamp)"))
                .satisfies(e -> assertThat(e.code()).isEqualTo(ErrorCode.METHOD_AMBIGUOUS))
                .satisfies(e -> assertThat(e.candidates())
                        .containsExactly("date(java.security.Timestamp)", "date(java.sql.Timestamp)"));
        assertThatExceptionOfType(SidedoorException.class)
                .isThrownBy(() -> MethodResolver.resolve(Overloads.class, "overload"))
                .satisfies(e -> assertThat(e.candidates()).hasSize(5));
    }

    @ParameterizedTest
    @ValueSource(strings = { "none", "single()", "single(int)", "single(Integer,Integer)", "wait", "overload(Map$Entry,Inner)" })
    void 該当しなければMETHOD_NOT_FOUNDになる(String specification) {
        assertThatExceptionOfType(SidedoorException.class)
                .isThrownBy(() -> MethodResolver.resolve(Overloads.class, specification))
                .satisfies(e -> assertThat(e.code()).isEqualTo(ErrorCode.METHOD_NOT_FOUND));
    }

    @ParameterizedTest
    @ValueSource(strings = { "", "(", "a(", "a)", "a(int", "a(,)", "a(int,)", "a(List<String>)", "a(String...)", "1a", "a()b", "a.b" })
    void 書式の誤りはINVALID_REQUESTになる(String specification) {
        assertThatExceptionOfType(SidedoorException.class)
                .isThrownBy(() -> MethodResolver.resolve(Overloads.class, specification))
                .satisfies(e -> assertThat(e.code()).isEqualTo(ErrorCode.INVALID_REQUEST));
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', textBlock = """
            find(Long)                        | find(java.lang.Object)
            find(java.lang.Long)              | find(java.lang.Object)
            find(Object)                      | find(java.lang.Object)
            saveAll(Inner[])                  | saveAll(java.lang.Object[])
            saveAll(Object[])                 | saveAll(java.lang.Object[])
            save(Inner)                       | save(java.lang.Object)
            save(Object)                      | save(java.lang.Object)
            both(Inner, Long)                 | both(java.lang.Object,java.lang.Object)
            both(Object, Object)              | both(java.lang.Object,java.lang.Object)
            mixed(Inner, String)              | mixed(java.lang.Object,java.lang.String)
            mixed(Object, String)             | mixed(java.lang.Object,java.lang.String)
            save(cherry.sidedoor.resolve.MethodResolverTest$Overloads$Inner)   | save(java.lang.Object)
            save(cherry.sidedoor.resolve.MethodResolverTest.Overloads.Inner)   | save(java.lang.Object)
            """)
    void 総称型の引数は実際の型でも指定できる(String specification, String expected) {
        Method method = MethodResolver.resolve(LongRepository.class, specification);
        assertThat(MethodNotation.canonical(method)).isEqualTo(expected);
    }

    @Test
    void 境界のある型変数も実際の型で指定できる() {
        assertThat(MethodNotation.canonical(MethodResolver.resolve(LongBoundedRepository.class, "put(Long)")))
                .isEqualTo("put(java.lang.Number)");
        assertThat(MethodNotation.canonical(MethodResolver.resolve(LongBoundedRepository.class, "put(Number)")))
                .isEqualTo("put(java.lang.Number)");
    }

    @Test
    void 消去した型と実際の型を混ぜた指定は認めない() {
        assertThatExceptionOfType(SidedoorException.class)
                .isThrownBy(() -> MethodResolver.resolve(LongRepository.class, "both(Object, Long)"))
                .satisfies(e -> assertThat(e.code()).isEqualTo(ErrorCode.METHOD_NOT_FOUND));
        assertThatExceptionOfType(SidedoorException.class)
                .isThrownBy(() -> MethodResolver.resolve(LongRepository.class, "both(Inner, Object)"))
                .satisfies(e -> assertThat(e.code()).isEqualTo(ErrorCode.METHOD_NOT_FOUND));
    }

    @Test
    void 消去した型での一致を実際の型より優先する() {
        assertThat(MethodNotation.canonical(MethodResolver.resolve(PreferredPicker.class, "pick(String)")))
                .isEqualTo("pick(java.lang.String)");
        assertThat(MethodNotation.canonical(MethodResolver.resolve(PreferredPicker.class, "pick(Object)")))
                .isEqualTo("pick(java.lang.Object)");
    }

    @Test
    void 実際の型で複数該当すれば消去した型の表記を候補にして失敗する() {
        assertThatExceptionOfType(SidedoorException.class)
                .isThrownBy(() -> MethodResolver.resolve(LongSame.class, "same(Long)"))
                .satisfies(e -> assertThat(e.code()).isEqualTo(ErrorCode.METHOD_AMBIGUOUS))
                .satisfies(e -> assertThat(e.candidates())
                        .containsExactly("same(java.lang.Number)", "same(java.lang.Object)"));
    }

    @Test
    void 型変数は指定したクラスだけで解決する() {
        assertThatExceptionOfType(SidedoorException.class)
                .isThrownBy(() -> MethodResolver.resolve(GenericRepository.class, "find(Long)"))
                .satisfies(e -> assertThat(e.code()).isEqualTo(ErrorCode.METHOD_NOT_FOUND));
        assertThatExceptionOfType(SidedoorException.class)
                .isThrownBy(() -> MethodResolver.resolve(BoundedRepository.class, "put(Long)"))
                .satisfies(e -> assertThat(e.code()).isEqualTo(ErrorCode.METHOD_NOT_FOUND));
        assertThat(MethodNotation.canonical(MethodResolver.resolve(GenericRepository.class, "find(Object)")))
                .isEqualTo("find(java.lang.Object)");
    }

    @Test
    void 実際の型とも違う型の指定は見つからない() {
        assertThatExceptionOfType(SidedoorException.class)
                .isThrownBy(() -> MethodResolver.resolve(LongRepository.class, "find(java.lang.String)"))
                .satisfies(e -> assertThat(e.code()).isEqualTo(ErrorCode.METHOD_NOT_FOUND));
    }

    @Test
    void 実際の型の表記は消去した型と違うときだけ返す() {
        assertThat(actual(LongRepository.class, "find(Object)")).isEqualTo("find(Long)");
        assertThat(actual(LongRepository.class, "saveAll(Object[])")).isEqualTo("saveAll(Inner[])");
        assertThat(actual(LongRepository.class, "save(Object)")).isEqualTo("save(Inner)");
        assertThat(actual(LongRepository.class, "both(Object,Object)")).isEqualTo("both(Inner,Long)");
        assertThat(actual(LongRepository.class, "mixed(Object,String)")).isEqualTo("mixed(Inner,String)");
        assertThat(actual(LongBoundedRepository.class, "put(Number)")).isEqualTo("put(Long)");
    }

    @Test
    void 実際の型が消去した型と同じなら表記を返さない() {
        assertThat(actual(GenericRepository.class, "find(Object)")).isNull();
        assertThat(actual(GenericRepository.class, "saveAll(Object[])")).isNull();
        assertThat(actual(Overloads.class, "overload(Integer)")).isNull();
        assertThat(actual(Overloads.class, "overload(String[])")).isNull();
        assertThat(actual(StringRepositoryImpl.class, "find(String)")).isNull();
    }

    private static @Nullable String actual(Class<?> type, String specification) {
        return MethodNotation.actual(MethodResolver.resolve(type, specification), type);
    }

    @Test
    void 単純名による表記にする() {
        assertThat(MethodNotation.shortened(MethodResolver.resolve(Overloads.class, "overload(String[])")))
                .isEqualTo("overload(String[])");
        assertThat(MethodNotation.shortened(MethodResolver.resolve(Overloads.class, "overload(Entry,Inner)")))
                .isEqualTo("overload(Entry,Inner)");
    }
}
