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

package cherry.sidedoor.value;

import java.time.temporal.Temporal;
import java.util.Date;
import java.util.UUID;
import java.util.regex.Pattern;

import cherry.sidedoor.value.ValueSnapshot.Omitted;
import cherry.sidedoor.value.ValueSnapshot.Scalar;

/** 同じ処理でも毎回変わりそうな値。日時、UUID、乱数から作ったトークンやハッシュ値など。形だけから見当を付ける。 */
public final class VolatileValues {

    /** 文と区別できるよう、区切りのない長いもので、英字と数字の両方を含むもの。 */
    private static final Pattern TOKEN = Pattern
            .compile("(?=.*[0-9])(?=.*[A-Za-z])[A-Za-z0-9+/=_.$-]{16,}");

    private VolatileValues() {
    }

    /** バイト列を、乱数やハッシュ値とみなす長さ。Base64 にすると、これより長い。 */
    private static final int MIN_BYTES_TEXT = 22;

    /** 2つの違う値が、どちらも毎回変わりそうな値か。 */
    static boolean varies(ValueSnapshot base, ValueSnapshot target) {
        return switch (base) {
            case Scalar scalar when target instanceof Scalar other -> scalar.type() == other.type()
                    && (isPointInTime(scalar) || (isRandom(scalar) && isRandom(other)
                            && scalar.text().length() == other.text().length()));
            // 隠した値の多くはハッシュ値で、同じパスワードでも毎回変わる。
            case Omitted omitted when target instanceof Omitted other -> omitted.isSecret() && other.isSecret();
            default -> false;
        };
    }

    /** 日時か。 */
    public static boolean isPointInTime(Scalar scalar) {
        return Temporal.class.isAssignableFrom(scalar.type()) || Date.class.isAssignableFrom(scalar.type());
    }

    /** 乱数から作ったような値か。 */
    public static boolean isRandom(Scalar scalar) {
        return scalar.type() == UUID.class || (scalar.type() == String.class && TOKEN.matcher(scalar.text()).matches())
                || (scalar.type() == byte[].class && scalar.text().length() >= MIN_BYTES_TEXT);
    }
}
