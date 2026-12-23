package cherry.sidedoor.stub;

import org.jspecify.annotations.Nullable;

/** スタブのスクリプトを実行できなかった、または結果を戻り値の型へ変換できなかったことを表す例外。 */
public class StubExecutionException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    StubExecutionException(String message, @Nullable Throwable cause) {
        super(message, cause);
    }
}
