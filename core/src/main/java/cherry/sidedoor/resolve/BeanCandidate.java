package cherry.sidedoor.resolve;

/**
 * Bean の候補。
 *
 * @param className 利用者が定義したクラス(プロキシのクラスではない)の名前
 */
public record BeanCandidate(String beanName, String className) {
}
