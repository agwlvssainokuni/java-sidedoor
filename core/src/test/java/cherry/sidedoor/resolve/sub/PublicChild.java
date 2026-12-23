package cherry.sidedoor.resolve.sub;

/** コンパイラは、親が public でないメソッドを公開するための bridge をこのクラスに生成する。 */
public class PublicChild extends HiddenParent {
}

class HiddenParent {

    public String visible() {
        return "visible";
    }
}
