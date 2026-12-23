package cherry.sidedoor.autoconfigure;

import org.jspecify.annotations.Nullable;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * HTTP API の設定。
 *
 * @param enabled HTTP API を有効にするか
 * @param key 共有キー。項目がないときだけ、保護なしとする
 * @param header 共有キーを受け取るヘッダの名前
 */
@ConfigurationProperties("sidedoor.api")
public record SidedoorApiProperties(@DefaultValue("true") boolean enabled, @Nullable String key,
        @DefaultValue("X-Sidedoor-Api-Key") String header) {

    public SidedoorApiProperties {
        if (key != null && key.isBlank()) {
            throw new IllegalArgumentException("sidedoor.api.key が空です。保護しない場合は、項目自体を設定しないでください");
        }
        if (header.isBlank()) {
            throw new IllegalArgumentException("sidedoor.api.header が空です");
        }
    }

    /** 共有キーをログに出さない。 */
    @Override
    public String toString() {
        return "SidedoorApiProperties[enabled=%s, key=%s, header=%s]".formatted(enabled, key == null ? null : "***",
                header);
    }
}
