package cherry.sidedoor.resolve;

import org.jspecify.annotations.Nullable;
import org.springframework.util.ClassUtils;

import cherry.sidedoor.ErrorCode;
import cherry.sidedoor.SidedoorException;

/** 対象アプリのクラスローダーで、名前からクラスを得る。 */
public class ClassResolver {

    private final @Nullable ClassLoader classLoader;

    public ClassResolver(@Nullable ClassLoader classLoader) {
        this.classLoader = classLoader;
    }

    public Class<?> resolve(String className) {
        String name = className.strip();
        try {
            Class<?> type = ClassUtils.forName(name, classLoader);
            if (!type.isPrimitive() && !type.isArray()) {
                return type;
            }
        } catch (ClassNotFoundException e) {
            // 下で報告する。
        } catch (LinkageError e) {
            throw new SidedoorException(ErrorCode.CLASS_NOT_FOUND, "クラスを読み込めません: " + name, e);
        }
        throw new SidedoorException(ErrorCode.CLASS_NOT_FOUND, "クラスが見つかりません: " + name);
    }
}
