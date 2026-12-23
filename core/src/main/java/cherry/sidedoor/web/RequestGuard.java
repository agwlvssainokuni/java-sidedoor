/*
 * Copyright 2026 agwlvssainokuni
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package cherry.sidedoor.web;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;

import jakarta.servlet.http.HttpServletRequest;

import org.jspecify.annotations.Nullable;
import org.springframework.web.cors.CorsUtils;

import cherry.sidedoor.ErrorCode;
import cherry.sidedoor.SidedoorException;

/** 受け付けてよい要求かどうかの検証。 */
public class RequestGuard {

    private final byte @Nullable [] key;

    private final String header;

    /**
     * @param key 共有キー。null なら検証しない
     * @param header 共有キーを受け取るヘッダの名前
     */
    public RequestGuard(@Nullable String key, String header) {
        // HTTP のヘッダの値は前後の空白が除かれて届く。
        this.key = key == null ? null : key.strip().getBytes(StandardCharsets.UTF_8);
        this.header = header;
    }

    void verify(HttpServletRequest request) {
        if (isCrossOrigin(request)) {
            throw new SidedoorException(ErrorCode.CROSS_ORIGIN, "別オリジンのページからの要求は受け付けません");
        }
        if (key != null && !hasKey(request, key)) {
            throw new SidedoorException(ErrorCode.UNAUTHORIZED, "共有キーが正しくありません");
        }
    }

    /** ブラウザが判定したもの({@code Sec-Fetch-Site})があれば従い、なければ {@code Origin} と要求先を比べる。 */
    private static boolean isCrossOrigin(HttpServletRequest request) {
        String site = request.getHeader("Sec-Fetch-Site");
        if (site != null) {
            // none は、アドレスバーへの入力など、ページから送られたのではない要求。
            return !site.equals("same-origin") && !site.equals("none");
        }
        try {
            return CorsUtils.isCorsRequest(request);
        } catch (IllegalArgumentException e) {
            return true;
        }
    }

    private boolean hasKey(HttpServletRequest request, byte[] key) {
        String value = request.getHeader(header);
        // 多くのサーブレットコンテナは、ヘッダのバイト列を ISO-8859-1 の文字列として渡す。
        return value != null && (MessageDigest.isEqual(key, value.getBytes(StandardCharsets.UTF_8))
                || MessageDigest.isEqual(key, value.getBytes(StandardCharsets.ISO_8859_1)));
    }
}
