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
