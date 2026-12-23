package cherry.sidedoor.resolve;

import java.lang.reflect.Method;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/** メソッドの表記。 */
public final class MethodNotation {

    private MethodNotation() {
    }

    /** 正規の表記。例 {@code find(java.lang.String[])} */
    public static String canonical(Method method) {
        return format(method, Class::getTypeName);
    }

    /** 単純名による表記。例 {@code find(String[])} */
    public static String shortened(Method method) {
        return format(method, Class::getSimpleName);
    }

    private static String format(Method method, Function<Class<?>, String> typeName) {
        return Stream.of(method.getParameterTypes()).map(typeName)
                .collect(Collectors.joining(",", method.getName() + "(", ")"));
    }
}
