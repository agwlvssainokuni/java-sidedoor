package cherry.sidedoor.demo;

import java.io.IOException;

import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBooleanProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.stereotype.Component;

import cherry.sidedoor.stub.StubFileLoader;

/** 起動時に、ファイルからスタブを一括登録する。 */
@Component
@ConditionalOnBooleanProperty("demo.stub-loader.enabled")
@EnableConfigurationProperties(StubLoaderProperties.class)
public class StubLoader implements ApplicationRunner {

    private final StubFileLoader stubFileLoader;

    private final StubLoaderProperties properties;

    public StubLoader(StubFileLoader stubFileLoader, StubLoaderProperties properties) {
        this.stubFileLoader = stubFileLoader;
        this.properties = properties;
    }

    @Override
    public void run(ApplicationArguments args) throws IOException {
        stubFileLoader.load(properties.directory());
    }
}
