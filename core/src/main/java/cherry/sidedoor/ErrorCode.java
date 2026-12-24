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
    RECORD_NOT_FOUND(404),
    PATH_NOT_FOUND(404),
    HTTP_METHOD_NOT_ALLOWED(405),
    BEAN_AMBIGUOUS(409),
    METHOD_AMBIGUOUS(409),
    UNSUPPORTED_MEDIA_TYPE(415),
    SCRIPT_UNAVAILABLE(422),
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
