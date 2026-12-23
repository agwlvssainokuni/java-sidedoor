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
