package cherry.sidedoor.stub;

import java.nio.file.Path;

import org.jspecify.annotations.Nullable;

/**
 * スクリプトファイル1件の登録結果。
 *
 * @param className 親ディレクトリ名で指定されたクラス名
 * @param method ファイル名で指定されたメソッド
 * @param error 登録に失敗した原因。成功したときは null
 */
public record StubFileResult(Path file, String className, String method, @Nullable Throwable error) {

    public boolean succeeded() {
        return error == null;
    }
}
