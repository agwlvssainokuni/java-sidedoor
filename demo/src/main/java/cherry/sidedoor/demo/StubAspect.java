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

    @Around("execution(* cherry.sidedoor.demo.SampleService.*(..))")
    public @Nullable Object around(ProceedingJoinPoint pjp) throws Throwable {
        return stubs.around(pjp);
    }
}
