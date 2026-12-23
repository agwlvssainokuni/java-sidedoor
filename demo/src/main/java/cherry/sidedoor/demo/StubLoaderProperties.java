package cherry.sidedoor.demo;

import java.nio.file.Path;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * 起動時のスタブ一括登録の設定。
 *
 * @param enabled 一括登録するか
 * @param directory スクリプトファイルを置いたディレクトリ
 */
@ConfigurationProperties("demo.stub-loader")
public record StubLoaderProperties(@DefaultValue("false") boolean enabled,
        @DefaultValue("stub-samples") Path directory) {
}
