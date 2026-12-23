package cherry.sidedoor;

/** 操作を実行できなかった理由。名前と HTTP ステータスは API の契約の一部。 */
public enum ErrorCode {

    INVALID_REQUEST(400),
    UNAUTHORIZED(401),
    CROSS_ORIGIN(403),
    CLASS_NOT_FOUND(404),
    BEAN_NOT_FOUND(404),
    METHOD_NOT_FOUND(404),
    STUB_NOT_FOUND(404),
    BEAN_AMBIGUOUS(409),
    METHOD_AMBIGUOUS(409),
    UNSUPPORTED_MEDIA_TYPE(415),
    SCRIPT_ERROR(422),
    ARGUMENT_MISMATCH(422),
    INTERNAL_ERROR(500);

    private final int status;

    ErrorCode(int status) {
        this.status = status;
    }

    public int status() {
        return status;
    }
}
