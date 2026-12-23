package cherry.sidedoor.stub;

import java.lang.reflect.Method;

import cherry.sidedoor.resolve.MethodNotation;

/**
 * 登録されたスタブ。
 *
 * @param type 登録時に指定されたクラス
 * @param method 対象のメソッド。継承したメソッドのときは、{@code type} の親で宣言されている
 * @param script 戻り値を作るスクリプト
 */
public record Stub(Class<?> type, Method method, String script) {

    public String className() {
        return type.getName();
    }

    /** メソッドの正規の表記。 */
    public String notation() {
        return MethodNotation.canonical(method);
    }
}
