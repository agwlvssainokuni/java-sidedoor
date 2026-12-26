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

package cherry.sidedoor.stub;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;

import java.util.List;

import org.aspectj.lang.ProceedingJoinPoint;
import org.aspectj.lang.annotation.Around;
import org.aspectj.lang.annotation.Aspect;
import org.junit.jupiter.api.Test;
import org.springframework.aop.aspectj.annotation.AspectJProxyFactory;
import org.springframework.context.support.StaticApplicationContext;

import cherry.sidedoor.record.CallRecord;
import cherry.sidedoor.record.CallRecorder;
import cherry.sidedoor.record.RequestRecording;
import cherry.sidedoor.resolve.ClassResolver;
import cherry.sidedoor.script.ScriptEvaluator;
import cherry.sidedoor.script.ValueConverter;

/** 同じメソッドの複数のスタブを、{@code proceed()} で順に動かす。 */
class StubChainTest {

    public record Item(int id, String name) {
    }

    public interface Finder {

        String find(String key);
    }

    public static class Service implements Finder {

        private int count;

        @Override
        public String find(String key) {
            count++;
            return "元:" + key;
        }

        public Item item() {
            return new Item(0, "元");
        }

        public void fail(String key) {
            count++;
            throw new IllegalArgumentException(key);
        }
    }

    @Aspect
    static class StubAspect {

        private final StubInterception stubs;

        StubAspect(StubInterception stubs) {
            this.stubs = stubs;
        }

        @Around("execution(* cherry.sidedoor.stub.StubChainTest.Service.*(..))")
        public Object around(ProceedingJoinPoint pjp) throws Throwable {
            return stubs.around(pjp);
        }
    }

    private static final String SERVICE = Service.class.getName();

    private final ScriptEvaluator scriptEvaluator = new ScriptEvaluator(new StaticApplicationContext(),
            getClass().getClassLoader());

    private final StubRegistry registry = new StubRegistry(new ClassResolver(getClass().getClassLoader()),
            scriptEvaluator);

    private final CallRecorder recorder = new CallRecorder();

    private final Service target = new Service();

    private final Service service = proxy();

    private Service proxy() {
        AspectJProxyFactory factory = new AspectJProxyFactory(target);
        factory.setProxyTargetClass(true);
        factory.addAspect(new StubAspect(new StubInterception(registry, scriptEvaluator,
                new ValueConverter(getClass().getClassLoader()), recorder)));
        return factory.getProxy();
    }

    private Stub register(String method, String name, String script) {
        return registry.register(SERVICE, method, name, script);
    }

    /** 1つのリクエストの中で動かし、記録した呼出しを返す。 */
    private CallRecord record(Runnable action) {
        RequestRecording recording = recorder.start("GET /");
        try (CallRecorder.Binding _ = recorder.bind(recording)) {
            action.run();
        }
        recorder.finish(recording, 200);
        return recorder.records().getFirst().calls().getFirst();
    }

    /** 登録した順によらない。 */
    @Test
    void 名前の順に動かし名前のないものを元の処理のすぐ前に動かす() {
        register("find", "", "'なし(' + proceed() + ')'");
        register("find", "b", "'b(' + proceed() + ')'");
        register("find", "a", "'a(' + proceed() + ')'");
        assertThat(service.find("x")).isEqualTo("a(b(なし(元:x)))");
        assertThat(target.count).isEqualTo(1);
        registry.remove(SERVICE, "find", "b");
        assertThat(service.find("x")).isEqualTo("a(なし(元:x))");
    }

    /** 記録から作るスクリプトと、手で書いたものを一緒に使う。 */
    @Test
    void 条件に合わなければ次へ進み合えばその先は動かさない() {
        Stub first = register("find", "A-001", "arg0 === 'A-001' ? '1番' : proceed()");
        Stub second = register("find", "A-002", "arg0 === 'A-002' ? '2番' : proceed()");
        Stub last = register("find", "", "'手書き:' + proceed()");
        assertThat(List.of("A-001", "A-002", "A-003")).extracting(service::find)
                .containsExactly("1番", "2番", "手書き:元:A-003");
        assertThat(target.count).isEqualTo(1);
        assertThat(List.of(first, second, last)).extracting(Stub::runs).containsExactly(3L, 2L, 1L);
        // そのまま渡したスタブは、差し替えたと数えない。
        assertThat(List.of(first, second, last)).extracting(Stub::replaced).containsExactly(1L, 1L, 1L);
    }

    @Test
    void 次のスタブの値は戻り値の型にして渡しそのまま返せば変換し直さない() {
        register("item", "b", "({id: 7, name: '次'})");
        register("item", "a", "const item = proceed(); if (item.id() !== 7) throw new Error('型が違う'); item");
        assertThat(service.item()).isEqualTo(new Item(7, "次"));
        assertThat(registry.get(SERVICE, "item", "a").replaced()).isZero();
        assertThat(registry.get(SERVICE, "item", "b").replaced()).isOne();
    }

    @Test
    void 次のスタブや元の処理の例外を捕まえられそのままにすれば呼出し元へ届く() {
        Stub inner = register("fail", "b", "proceed()");
        Stub outer = register("fail", "a", "proceed()");
        assertThat(catchThrowable(() -> service.fail("x"))).isExactlyInstanceOf(IllegalArgumentException.class);
        assertThat(List.of(inner, outer)).extracting(Stub::replaced).containsExactly(0L, 0L);

        register("fail", "b", "throw new (Java.type('java.lang.UnsupportedOperationException'))('次')");
        assertThat(catchThrowable(() -> service.fail("x"))).isExactlyInstanceOf(UnsupportedOperationException.class);
        register("fail", "a", "try { proceed() } catch (e) { }");
        service.fail("x");
        assertThat(target.count).isEqualTo(1);
    }

    @Test
    void 次のスタブの誤りはどのスタブのものか分かる() {
        Stub b = register("find", "b", "none");
        Stub a = register("find", "a", "proceed()");
        assertThat(catchThrowable(() -> service.find("x"))).isInstanceOf(StubExecutionException.class)
                .hasMessageContaining(SERVICE + "#find(java.lang.String)@b: スクリプトを実行できません: ReferenceError");
        assertThat(List.of(a, b)).extracting(Stub::failed).containsExactly(0L, 1L);
        assertThat(List.of(a, b)).extracting(Stub::replaced).containsExactly(0L, 0L);
        assertThat(b.failure()).startsWith("スクリプトを実行できません: ReferenceError");
        assertThat(a.failure()).isNull();
    }

    @Test
    void proceedを繰り返せばそのたびに次へ進む() {
        Stub inner = register("find", "b", "'b:' + proceed()");
        register("find", "a", "proceed() + '/' + proceed()");
        assertThat(service.find("x")).isEqualTo("b:元:x/b:元:x");
        assertThat(inner.runs()).isEqualTo(2);
        assertThat(target.count).isEqualTo(2);
    }

    /** インタフェースに登録したものは、クラスに登録したものの後になる。 */
    @Test
    void 呼出しの対象のクラスに近いものを先にする() {
        registry.register(Finder.class.getName(), "find", "a", "'IF(' + proceed() + ')'");
        register("find", "b", "'クラス(' + proceed() + ')'");
        assertThat(service.find("x")).isEqualTo("クラス(IF(元:x))");
    }

    /** 名前のない「いつも返す」スタブが、インタフェースに登録した名前のあるものを隠さないようにする。 */
    @Test
    void 名前のないものはどのクラスに登録しても最後にする() {
        registry.register(Finder.class.getName(), "find", "a", "'IF(' + proceed() + ')'");
        registry.register(Finder.class.getName(), "find", "", "'IF名前なし(' + proceed() + ')'");
        register("find", "", "'クラス名前なし(' + proceed() + ')'");
        assertThat(service.find("x")).isEqualTo("IF(クラス名前なし(IF名前なし(元:x)))");
    }

    @Test
    void 先のスタブが次へ進まなければ後のスタブは動かなかったと数える() {
        Stub c = register("find", "c", "proceed()");
        Stub b = register("find", "b", "arg0 === 'b' ? 'B' : proceed()");
        Stub a = register("find", "a", "arg0 === 'a' ? 'A' : arg0 === 'x' ? missing : proceed()");
        assertThat(service.find("a")).isEqualTo("A");
        assertThat(service.find("b")).isEqualTo("B");
        assertThat(service.find("c")).isEqualTo("元:c");
        assertThat(catchThrowable(() -> service.find("x"))).isInstanceOf(StubExecutionException.class);
        assertThat(List.of(a, b, c)).extracting(Stub::runs).containsExactly(4L, 2L, 1L);
        assertThat(List.of(a, b, c)).extracting(Stub::skipped).containsExactly(0L, 2L, 3L);
    }

    @Test
    void どれかのスタブが差し替えれば記録に残しどれもそのままなら残さない() {
        register("find", "b", "arg0 === 'x' ? '差替え' : proceed()");
        register("find", "a", "proceed()");
        CallRecord replaced = record(() -> service.find("x"));
        assertThat(replaced.stubbed()).isTrue();
        assertThat(replaced.replaced()).isTrue();
        assertThat(replaced.result().text()).isEqualTo("\"差替え\"");
        CallRecord passed = record(() -> service.find("y"));
        assertThat(passed.stubbed()).isTrue();
        assertThat(passed.replaced()).isFalse();
    }
}
