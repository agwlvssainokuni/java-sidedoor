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

package cherry.sidedoor.invoke;

import java.lang.reflect.Method;

import org.jspecify.annotations.Nullable;
import org.springframework.aop.framework.Advised;
import org.springframework.aop.support.AopUtils;

import cherry.sidedoor.resolve.ProxiedMethods;

/**
 * リフレクションで呼び出すメソッドとオブジェクト。
 *
 * @param object 静的メソッドのときは null
 */
record InvocationTarget(Method method, @Nullable Object object) {

    /**
     * アスペクトが効くよう、できるだけプロキシに対して呼び出す。プロキシで横取りできないメソッド(private、final など)を
     * プロキシに対して呼ぶと、初期化されていないフィールドを参照するため、内側の実体に対して呼び出す。
     */
    static InvocationTarget select(Method method, @Nullable Object bean) {
        if (bean == null || !AopUtils.isAopProxy(bean)) {
            return new InvocationTarget(method, bean);
        }
        Method proxied = ProxiedMethods.find(method, bean);
        return proxied == null ? new InvocationTarget(method, unwrap(bean)) : new InvocationTarget(proxied, bean);
    }

    @SuppressWarnings("ReferenceEquality") // 同じオブジェクトかどうかを調べる
    private static Object unwrap(Object proxy) {
        Object current = proxy;
        try {
            while (current instanceof Advised advised) {
                Object target = advised.getTargetSource().getTarget();
                if (target == null) {
                    break;
                }
                current = target;
            }
        } catch (Exception e) {
            throw new IllegalStateException("プロキシの実体を取得できません: " + proxy.getClass().getName(), e);
        }
        if (current == proxy) {
            throw new IllegalStateException("プロキシの実体を取得できません: " + proxy.getClass().getName());
        }
        return current;
    }
}
