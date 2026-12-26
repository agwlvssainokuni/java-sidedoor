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

package cherry.sidedoor.cli;

import java.util.ArrayList;
import java.util.List;

import org.jspecify.annotations.Nullable;

import tools.jackson.databind.JsonNode;

/** テキスト出力用の整形。1要素が1項目で、複数行になる項目は表示時に字下げする。 */
final class Render {

    private static final int STACK_LINES = 5;
    private static final int MAX_CAUSES = 20;

    private Render() {
    }

    /** 失敗した応答の説明。 */
    static List<String> failure(Api.Reply reply) {
        List<String> d = new ArrayList<>();
        JsonNode body = reply.body();
        if (reply.error() != null) {
            d.add("error: " + reply.error());
        } else if (body != null && "THREW".equals(Json.str(body, "outcome"))) {
            d.add("error: 呼び出したメソッドが例外を投げました");
            exception(d, "exception", body.get("exception"), true);
        } else if (body != null && Json.str(body, "code") != null) {
            d.add("error: " + Json.str(body, "code") + " (HTTP " + reply.status() + "): "
                    + Json.str(body, "message"));
            JsonNode candidates = body.get("candidates");
            if (candidates != null && candidates.isArray()) {
                List<String> names = new ArrayList<>();
                candidates.forEach(c -> names.add(c.asString()));
                d.add("candidates: " + String.join(", ", names));
            }
            exception(d, "exception", body.get("exception"), true);
        } else {
            d.add("error: 想定外の応答です (HTTP " + reply.status() + "): " + Json.MAPPER.writeValueAsString(body));
        }
        return d;
    }

    /** 失敗した応答の説明を、ほかの文に続けられる形にしたもの。 */
    static String reason(Api.Reply reply) {
        return String.join("\n  ", failure(reply)).replaceFirst("^error: ", "");
    }

    /** 例外と原因の連鎖。スタックトレースは最も外側のものだけ、先頭の数行を出す。 */
    static void exception(List<String> out, String label, @Nullable JsonNode ex, boolean withStack) {
        for (int depth = 0; ex != null && ex.isObject() && depth < MAX_CAUSES; depth++) {
            String message = Json.str(ex, "message");
            out.add((depth == 0 ? label : "caused by") + ": " + Json.str(ex, "type")
                    + (message == null ? "" : ": " + message));
            JsonNode stack = ex.get("stackTrace");
            if (withStack && depth == 0 && stack != null && stack.isArray()) {
                int shown = Math.min(STACK_LINES, stack.size());
                for (int i = 0; i < shown; i++) {
                    out.add("  at " + stack.get(i).asString());
                }
                if (stack.size() > shown) {
                    out.add("  ... (" + (stack.size() - shown) + " more)");
                }
            }
            ex = ex.get("cause");
        }
    }

    /** 先頭行は {@code indent}、続く行はさらに2字下げて返す。 */
    static String indent(String text, String indent) {
        return indent + text.replace("\r\n", "\n").replace("\n", "\n" + indent + "  ");
    }
}
