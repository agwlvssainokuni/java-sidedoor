package cherry.sidedoor.script;

import org.jspecify.annotations.Nullable;

/**
 * スクリプトの評価結果。
 *
 * @param value 最後の式の値を Java の値にしたもの
 * @param undefined 値がなかった(最上位が {@code undefined} だった)か。null の値とは区別する
 */
public record ScriptResult(@Nullable Object value, boolean undefined) {
}
