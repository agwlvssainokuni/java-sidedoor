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

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import picocli.CommandLine.Command;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;

@Command(name = "invoke", description = "ファイルごとにメソッドを呼び出す", mixinStandardHelpOptions = false)
final class InvokeCommand extends FileCommand {

    @Override
    boolean readsContent() {
        return true;
    }

    @Override
    boolean sendsBean() {
        return true;
    }

    @Override
    Api.Reply send(Api api, ScriptFile file, String content, String beanName) {
        ObjectNode body = Json.MAPPER.createObjectNode();
        body.put("className", file.className());
        body.put("method", file.method());
        if (beanName != null) {
            body.put("beanName", beanName);
        }
        body.put("script", content);
        return api.call("POST", "/invocations", Map.of(), Json.MAPPER.writeValueAsString(body));
    }

    @Override
    boolean succeeded(Api.Reply reply) {
        return reply.status() == 200 && reply.isObject() && "RETURNED".equals(Json.str(reply.body(), "outcome"));
    }

    @Override
    List<String> successDetails(JsonNode body) {
        Map<String, String> m = new LinkedHashMap<>();
        m.put("type", Json.str(body, "type"));
        String text = Json.str(body, "text");
        m.put("text", text != null ? text : String.valueOf(body.get("value")));
        JsonNode err = body.get("serializationError");
        List<String> d = new java.util.ArrayList<>();
        m.forEach((k, v) -> {
            if (v != null) {
                d.add(k + ": " + v);
            }
        });
        if (err != null) {
            Render.exception(d, "serializationError", err, false);
        }
        return d;
    }
}
