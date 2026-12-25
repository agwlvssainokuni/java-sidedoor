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

package cherry.sidedoor.demo;

import org.aspectj.lang.ProceedingJoinPoint;
import org.aspectj.lang.annotation.Around;
import org.aspectj.lang.annotation.Aspect;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

import cherry.sidedoor.stub.StubInterception;

/** スタブで差し替えられるメソッドの範囲を宣言する。 */
@Aspect
@Component
public class StubAspect {

    private final StubInterception stubs;

    public StubAspect(StubInterception stubs) {
        this.stubs = stubs;
    }

    @Around("execution(* cherry.sidedoor.demo.SampleService.*(..))"
            + " || execution(* cherry.sidedoor.demo.shop.service..*(..))"
            + " || execution(* cherry.sidedoor.demo.shop.repository..*(..))"
            + " || execution(* cherry.sidedoor.demo.shop.external..*(..))")
    public @Nullable Object around(ProceedingJoinPoint pjp) throws Throwable {
        return stubs.around(pjp);
    }
}
