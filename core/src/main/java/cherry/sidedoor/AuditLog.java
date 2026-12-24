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

import java.util.regex.Pattern;

import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** 呼出しと、スタブの登録・解除、記録の開始・停止・消去の監査ログ。 */
public final class AuditLog {

    private static final Logger LOG = LoggerFactory.getLogger("cherry.sidedoor.audit");

    /** 行を分けて偽の記録を作れる、改行などの制御文字。 */
    private static final Pattern CONTROL = Pattern.compile("[\\p{Cntrl}\\u0085\\u2028\\u2029]");

    private AuditLog() {
    }

    /**
     * 操作を記録する。
     *
     * @param source 操作の出どころ(接続元アドレスなど)
     * @param script スクリプトの本文。DEBUG でだけ出力する
     */
    public static void record(String operation, @Nullable String className, @Nullable String method, String result,
            String source, @Nullable String script) {
        LOG.info("{} class={} method={} result={} from={}", operation, sanitize(className), sanitize(method),
                sanitize(result), sanitize(source));
        if (script != null && LOG.isDebugEnabled()) {
            LOG.debug("{} class={} method={} script={}", operation, sanitize(className), sanitize(method),
                    sanitize(script));
        }
    }

    /** 制御文字を {@code \\u000a} の形に置き換える。 */
    private static String sanitize(@Nullable String value) {
        return value == null ? "-"
                : CONTROL.matcher(value).replaceAll(match -> "\\\\u%04x".formatted((int) match.group().charAt(0)));
    }
}
