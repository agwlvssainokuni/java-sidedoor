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

import org.junit.jupiter.api.Test;
import org.springframework.aop.framework.ProxyFactory;

import cherry.sidedoor.resolve.MethodResolverTest.AnyNumber;
import cherry.sidedoor.resolve.MethodResolverTest.BoxedByGenericParent;
import cherry.sidedoor.resolve.MethodResolverTest.ChildOfExposedEcho;
import cherry.sidedoor.resolve.MethodResolverTest.Echo;
import cherry.sidedoor.resolve.MethodResolverTest.ExposedEcho;
import cherry.sidedoor.resolve.MethodResolverTest.FindString;
import cherry.sidedoor.resolve.MethodResolverTest.GenericNumber;
import cherry.sidedoor.resolve.MethodResolverTest.InheritingImplementation;
import cherry.sidedoor.resolve.MethodResolverTest.IntFirst;
import cherry.sidedoor.resolve.MethodResolverTest.IntegerFirst;
import cherry.sidedoor.resolve.MethodResolverTest.IntegerNumber;
import cherry.sidedoor.resolve.MethodResolverTest.IntegerNumberParent;
import cherry.sidedoor.resolve.MethodResolverTest.Repository;
import cherry.sidedoor.resolve.MethodResolverTest.StringEcho;
import cherry.sidedoor.resolve.MethodResolverTest.WiderReturn;
import cherry.sidedoor.resolve.MethodResolverTest.WiderReturnNumber;
import cherry.sidedoor.resolve.sub.NarrowParent;
import cherry.sidedoor.resolve.sub.PublicIntNumber;
import cherry.sidedoor.resolve.sub.WideningParent;

class MethodSelectionTest {

    private static Method method(Class<?> type, String name, Class<?>... parameterTypes) throws Exception {
        return type.getDeclaredMethod(name, parameterTypes);
    }

    @Test
    void 総称型の親や総称型でないインタフェースのメソッドは実際に動くメソッドになる() throws Exception {
        Method find = method(FindString.class, "find", String.class);
        assertThat(MethodSelection.specific(method(Repository.class, "find", Object.class),
                InheritingImplementation.class)).isEqualTo(find);
        assertThat(MethodSelection.specific(find, InheritingImplementation.class)).isEqualTo(find);

        Method echo = method(Echo.class, "echo", Object.class);
        Method exposed = method(StringEcho.class, "echo", String.class);
        assertThat(MethodSelection.specific(exposed, ExposedEcho.class)).isEqualTo(echo);
        assertThat(MethodSelection.specific(echo, ExposedEcho.class)).isEqualTo(echo);

        Method overriding = method(ChildOfExposedEcho.class, "echo", String.class);
        assertThat(MethodSelection.specific(exposed, ChildOfExposedEcho.class)).isEqualTo(overriding);
        assertThat(MethodSelection.specific(echo, ChildOfExposedEcho.class)).isEqualTo(overriding);
    }

    /** 期待値は、Java のコードから {@code Integer} の値を渡して呼んだときに動くメソッド。 */
    @Test
    void 引数がintとIntegerのように違うだけのメソッドを取り違えない() throws Exception {
        IntegerNumber generic = new BoxedByGenericParent();
        assertThat(generic.number(Integer.valueOf(1))).isEqualTo("Integer");
        assertThat(MethodSelection.specific(method(IntegerNumber.class, "number", Integer.class),
                BoxedByGenericParent.class)).isEqualTo(method(GenericNumber.class, "number", Object.class));

        assertThat(new PublicIntNumber().number(Integer.valueOf(1))).isEqualTo("Integer");
        Method hidden = method(PublicIntNumber.class.getSuperclass(), "number", Integer.class);
        assertThat(MethodSelection.specific(hidden, PublicIntNumber.class)).isEqualTo(hidden);

        WiderReturn wider = new WiderReturnNumber();
        assertThat(wider.number(Integer.valueOf(1))).isEqualTo("Integer");
        assertThat(MethodSelection.specific(method(WiderReturn.class, "number", Integer.class),
                WiderReturnNumber.class)).isEqualTo(method(IntegerNumberParent.class, "number", Integer.class));
    }

    @Test
    void 総称型のインタフェースを実装するときも宣言の順によらずintとIntegerを取り違えない() throws Exception {
        for (Class<?> type : List.of(IntFirst.class, IntegerFirst.class)) {
            assertThat(MethodSelection.specific(method(AnyNumber.class, "number", Object.class), type))
                    .isEqualTo(method(type, "number", Integer.class));
        }
    }

    @Test
    void プロキシのクラスでは元のクラスで動くメソッドになる() throws Exception {
        ProxyFactory factory = new ProxyFactory(new BoxedByGenericParent());
        factory.setProxyTargetClass(true);
        assertThat(MethodSelection.specific(method(IntegerNumber.class, "number", Integer.class),
                factory.getProxy().getClass())).isEqualTo(method(GenericNumber.class, "number", Object.class));
    }

    @Test
    void 継承も実装もしていないクラスではそのままのメソッドになる() throws Exception {
        Method unrelated = method(StringEcho.class, "echo", String.class);
        assertThat(MethodSelection.specific(unrelated, Echo.class)).isEqualTo(unrelated);
    }

    interface Finder<T> {

        String find(T id);
    }

    /** {@link Finder#find} の実装は {@code find(Number)} で、{@code T} が何でも変わらない。 */
    static class NumberFinder<T extends Number> implements Finder<T> {

        public String find(Integer id) {
            return "Integer";
        }

        @Override
        public String find(Number id) {
            return "Number";
        }
    }

    static class IntegerFinder extends NumberFinder<Integer> {
    }

    static class OverridingFinder extends IntegerFinder {

        @Override
        public String find(Number id) {
            return "Overriding";
        }
    }

    @Test
    void bridgeの呼び先はbridgeを宣言したクラスで決まる() throws Exception {
        Method find = method(Finder.class, "find", Object.class);
        Finder<Integer> finder = new IntegerFinder();
        assertThat(finder.find(1)).isEqualTo("Number");
        assertThat(MethodSelection.specific(find, IntegerFinder.class))
                .isEqualTo(method(NumberFinder.class, "find", Number.class));

        finder = new OverridingFinder();
        assertThat(finder.find(1)).isEqualTo("Overriding");
        assertThat(MethodSelection.specific(find, OverridingFinder.class))
                .isEqualTo(method(OverridingFinder.class, "find", Number.class));
    }

    interface Hook {

        default String hook() {
            return "default";
        }
    }

    static class HookedChild extends WideningParent implements Hook {
    }

    @Test
    void 親の公開していないメソッドはサブクラスで公開したものになる() throws Exception {
        assertThat(MethodSelection.specific(method(NarrowParent.class, "find", int.class), HookedChild.class))
                .isEqualTo(method(WideningParent.class, "find", int.class));
        assertThat(new HookedChild().hook()).isEqualTo("widening");
        assertThat(MethodSelection.specific(method(NarrowParent.class, "hook"), HookedChild.class))
                .isEqualTo(method(WideningParent.class, "hook"));
    }
}
