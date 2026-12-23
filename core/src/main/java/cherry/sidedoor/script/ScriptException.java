package cherry.sidedoor.script;

import org.jspecify.annotations.Nullable;

/** スクリプトの構文エラー、評価中のエラー。 */
public class ScriptException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    private final @Nullable Throwable hostException;

    ScriptException(String message, @Nullable Throwable cause) {
        super(message, cause);
        this.hostException = null;
    }

    private ScriptException(Throwable hostException, String message) {
        super(message, hostException);
        this.hostException = hostException;
    }

    static ScriptException ofHostException(String message, Throwable hostException) {
        return new ScriptException(hostException, message);
    }

    /** スクリプトから Java の例外が投げられたときは、その例外。JavaScript のエラーのときは null。 */
    public @Nullable Throwable hostException() {
        return hostException;
    }
}
