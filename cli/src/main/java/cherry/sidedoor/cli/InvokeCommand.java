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

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import picocli.CommandLine.Command;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;

@Command(name = "invoke", description = "ファイルごとにメソッドを呼び出す", mixinStandardHelpOptions = false,
        footer = { "", FileCommand.LAYOUT, "", InvokeCommand.CONTENT })
final class InvokeCommand extends FileCommand {

    static final String CONTENT = """
            中身: 引数を並べた配列を書く(JavaScript)。引数のないメソッドなら、空でよい
              ["P001", 3]              引数が2つ
              [{id: 1, name: "bob"}]   record や POJO を1つ
              [[1, 2, 3]]              List を1つ
            同じ型の Bean が複数あるときは、先頭に「// @bean: 名前」と書いて選ぶ""";

    @Override
    Api.Reply send(Api api, ScriptFile file) throws IOException {
        String content = ScriptFile.read(file.path());
        String beanName = ScriptFile.beanName(content);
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
        return reply.ok() && "RETURNED".equals(Json.str(reply.body(), "outcome"));
    }

    @Override
    List<String> successDetails(JsonNode body) {
        List<String> d = new ArrayList<>();
        String type = Json.str(body, "type");
        if (type != null) {
            d.add("type: " + type);
        }
        d.add("text: " + Json.str(body, "text"));
        JsonNode err = body.get("serializationError");
        if (err != null) {
            Render.exception(d, "serializationError", err, false);
        }
        return d;
    }
}
