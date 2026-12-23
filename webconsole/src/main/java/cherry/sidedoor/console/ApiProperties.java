package cherry.sidedoor.console;

import java.net.URI;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * 対象アプリの API の共有キー。
 *
 * @param header 共有キーを載せるヘッダ名
 * @param key 共有キー。未設定なら付けない。空白のみは設定エラー
 */
@ConfigurationProperties("sidedoor.api")
public record ApiProperties(@DefaultValue("X-Sidedoor-Api-Key") String header, String key) {

    public ApiProperties {
        if (key != null && key.isBlank()) {
            throw new IllegalArgumentException("sidedoor.api.key が空白のみです。使わないなら未設定にしてください");
        }
        if (header == null || header.isBlank()) {
            throw new IllegalArgumentException("sidedoor.api.header が空です");
        }
        if (key != null) {
            // JDK の HttpClient が受け付けないヘッダ名・値は、要求時ではなく起動時に落とす。
            try {
                java.net.http.HttpRequest.newBuilder(URI.create("http://localhost/")).setHeader(header, key);
            } catch (IllegalArgumentException e) {
                throw new IllegalArgumentException("sidedoor.api.header または sidedoor.api.key が不正です: " + e.getMessage(), e);
            }
        }
    }

    @Override
    public String toString() {
        return "ApiProperties[header=" + header + ", key=" + (key == null ? "(未設定)" : "(設定済み)") + "]";
    }
}
