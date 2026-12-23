package cherry.sidedoor.cli;

import tools.jackson.core.StreamReadConstraints;
import tools.jackson.core.StreamWriteConstraints;
import tools.jackson.core.json.JsonFactory;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.cfg.JsonNodeFeature;
import tools.jackson.databind.json.JsonMapper;

/** JSON の読み書き。応答の数値は桁を落とさず、そのまま書き戻す。 */
final class Json {

    // 対象アプリの戻り値は大きな数値や深い入れ子を含みうるので、読み書きの上限を緩める
    private static final JsonFactory FACTORY = JsonFactory.builder()
            .streamReadConstraints(StreamReadConstraints.builder()
                    .maxNumberLength(1_000_000).maxStringLength(Integer.MAX_VALUE).maxNestingDepth(5000).build())
            .streamWriteConstraints(StreamWriteConstraints.builder().maxNestingDepth(5000).build())
            .build();

    static final JsonMapper MAPPER = JsonMapper.builder(FACTORY)
            .enable(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS)
            .disable(JsonNodeFeature.STRIP_TRAILING_BIGDECIMAL_ZEROES)
            .build();

    private Json() {
    }

    /** オブジェクトの文字列項目。なければ null。 */
    static String str(JsonNode node, String field) {
        if (node == null) {
            return null;
        }
        JsonNode v = node.get(field);
        return v != null && v.isString() ? v.stringValue() : null;
    }
}
