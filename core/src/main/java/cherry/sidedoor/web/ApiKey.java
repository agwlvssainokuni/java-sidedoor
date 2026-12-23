package cherry.sidedoor.web;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;

import jakarta.servlet.http.HttpServletRequest;

import org.jspecify.annotations.Nullable;

import cherry.sidedoor.ErrorCode;
import cherry.sidedoor.SidedoorException;

/** 共有キーによる要求の検証。 */
public class ApiKey {

    private final byte @Nullable [] key;

    private final String header;

    /**
     * @param key 共有キー。null なら検証しない
     * @param header 共有キーを受け取るヘッダの名前
     */
    public ApiKey(@Nullable String key, String header) {
        // HTTP のヘッダの値は前後の空白が除かれて届く。
        this.key = key == null ? null : key.strip().getBytes(StandardCharsets.UTF_8);
        this.header = header;
    }

    void verify(HttpServletRequest request) {
        if (key == null) {
            return;
        }
        String value = request.getHeader(header);
        // 多くのサーブレットコンテナは、ヘッダのバイト列を ISO-8859-1 の文字列として渡す。
        if (value == null || !(MessageDigest.isEqual(key, value.getBytes(StandardCharsets.UTF_8))
                || MessageDigest.isEqual(key, value.getBytes(StandardCharsets.ISO_8859_1)))) {
            throw new SidedoorException(ErrorCode.UNAUTHORIZED, "共有キーが正しくありません");
        }
    }
}
