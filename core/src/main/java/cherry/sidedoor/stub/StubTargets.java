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

import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Stream;

import org.springframework.util.ClassUtils;

import cherry.sidedoor.record.CallTarget;
import cherry.sidedoor.resolve.BeanResolver;
import cherry.sidedoor.resolve.MethodNotation;
import cherry.sidedoor.resolve.MethodResolver;

/** 横取りした呼出しを、スタブの対象として指定できる名前で表す。その名前で登録したスタブは、その呼出しに効く。 */
final class StubTargets {

    /** 調べるのに時間がかかるので、残しておく。 */
    private final Map<Invocation, CallTarget> targets = new ConcurrentHashMap<>();

    CallTarget of(Invocation invocation) {
        return targets.computeIfAbsent(invocation, StubTargets::find);
    }

    /** 利用者が定義したクラスを優先する。Bean の一覧に現れる名前と同じになる。 */
    private static CallTarget find(Invocation invocation) {
        Class<?> userClass = BeanResolver.userClass(invocation.targetClass());
        List<Class<?>> types = invocation.types().stream().filter(type -> !isGenerated(type)).toList();
        return Stream.concat(Stream.of(userClass), types.stream())
                .flatMap(type -> MethodResolver.candidates(type).stream()
                        .filter(method -> invocation.accepts(type, method))
                        .map(method -> target(type, method)))
                .findFirst()
                .orElseGet(() -> target(userClass, invocation.method()));
    }

    /** 実行時に作られ、再起動すると名前が変わりうるクラスか。 */
    private static boolean isGenerated(Class<?> type) {
        return Proxy.isProxyClass(type) || type.isHidden() || ClassUtils.getUserClass(type) != type;
    }

    private static CallTarget target(Class<?> type, Method method) {
        return new CallTarget(type.getName(), MethodNotation.canonical(method));
    }
}
