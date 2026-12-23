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

package cherry.sidedoor.console;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Map;
import java.util.Objects;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.AbstractValidatingPasswordEncoder;
import org.springframework.security.crypto.password.DelegatingPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.crypto.password.Pbkdf2PasswordEncoder;

/**
 * 設定ファイルのパスワードを照合する。
 *
 * <p>接頭辞なしは平文として、UTF-8 のバイト列を定数時間で比較する。{@code {bcrypt}} などは
 * {@link DelegatingPasswordEncoder} に任せる。平文が波括弧で始まる場合、{@code {id}} の
 * id が下の対応表にあるときだけ接頭辞とみなし、それ以外({@code {abc}x} など)は平文として扱う。
 * 対応表にある形で始まる平文は {@code {noop}} を前置して書く(例 {@code {noop}{bcrypt}x})。
 */
final class ConsolePasswordEncoder extends AbstractValidatingPasswordEncoder {

    private static final PasswordEncoder PLAIN = new AbstractValidatingPasswordEncoder() {
        @Override
        protected String encodeNonNullPassword(String raw) {
            return raw;
        }

        @Override
        protected boolean matchesNonNull(String raw, String stored) {
            return MessageDigest.isEqual(
                    raw.getBytes(StandardCharsets.UTF_8), stored.getBytes(StandardCharsets.UTF_8));
        }
    };

    private static final Map<String, PasswordEncoder> ENCODERS = Map.of(
            "bcrypt", new BCryptPasswordEncoder(),
            "pbkdf2@SpringSecurity_v5_8", Pbkdf2PasswordEncoder.defaultsForSpringSecurity_v5_8(),
            "noop", PLAIN);

    private final DelegatingPasswordEncoder delegating = new DelegatingPasswordEncoder("bcrypt", ENCODERS);

    private static boolean hasKnownPrefix(String stored) {
        if (!stored.startsWith("{")) {
            return false;
        }
        int end = stored.indexOf('}');
        return end > 0 && ENCODERS.containsKey(stored.substring(1, end));
    }

    @Override
    protected boolean matchesNonNull(String raw, String stored) {
        return hasKnownPrefix(stored) ? delegating.matches(raw, stored) : PLAIN.matches(raw, stored);
    }

    /** 利用者が見つからないときのダミー照合用。設定の保存には使わない。 */
    @Override
    protected String encodeNonNullPassword(String raw) {
        return Objects.requireNonNull(delegating.encode(raw));
    }
}
