package cherry.sidedoor.script;

import org.jspecify.annotations.Nullable;

/** 値を、引数や戻り値の型へ変換できなかったことを表す例外。 */
public class ValueConversionException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    ValueConversionException(String message, @Nullable Throwable cause) {
        super(message, cause);
    }
}
