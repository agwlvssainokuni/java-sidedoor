package cherry.sidedoor.invoke;

import org.jspecify.annotations.Nullable;

/**
 * 呼出しの結果。
 *
 * @param className 対象クラスの名前
 * @param method 呼び出したメソッドの正規の表記
 * @param value 戻り値。例外を投げたとき、{@code void} のときは null
 * @param thrown 呼び出したメソッドが投げた例外。正常に戻ったときは null
 */
public record InvocationResult(String className, String method, @Nullable Object value, @Nullable Throwable thrown) {
}
