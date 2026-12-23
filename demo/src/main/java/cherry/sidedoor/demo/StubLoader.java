package cherry.sidedoor.demo;

import java.io.IOException;
import java.io.UncheckedIOException;

import org.springframework.beans.factory.SmartInitializingSingleton;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBooleanProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.stereotype.Component;

import cherry.sidedoor.stub.StubFileLoader;

/**
 * 起動時に、ファイルからスタブを一括登録する。
 *
 * <p>起動直後の要求にもスタブが効くよう、Web サーバが受付を始める前、すべての Bean ができた時点で登録する
 * ({@code ApplicationRunner} では受付の開始より後になる)。
 */
@Component
@ConditionalOnBooleanProperty("demo.stub-loader.enabled")
@EnableConfigurationProperties(StubLoaderProperties.class)
public class StubLoader implements SmartInitializingSingleton {

    private final StubFileLoader stubFileLoader;

    private final StubLoaderProperties properties;

    public StubLoader(StubFileLoader stubFileLoader, StubLoaderProperties properties) {
        this.stubFileLoader = stubFileLoader;
        this.properties = properties;
    }

    @Override
    public void afterSingletonsInstantiated() {
        try {
            stubFileLoader.load(properties.directory());
        } catch (IOException e) {
            throw new UncheckedIOException("スタブのディレクトリを読めません: " + properties.directory(), e);
        }
    }
}
