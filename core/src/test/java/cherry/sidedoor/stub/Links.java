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

package cherry.sidedoor.stub;

import java.io.IOException;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.FileSystemException;
import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.jupiter.api.Assumptions;

/** テスト用のシンボリックリンク。 */
final class Links {

    private Links() {
    }

    /**
     * シンボリックリンクを作る。権限のない Windows では作れないため、そのテストを飛ばす。
     * Windows 以外で作れないのは異常なので、そのまま失敗させる。
     */
    static Path create(Path link, Path target) throws IOException {
        try {
            return Files.createSymbolicLink(link, target);
        } catch (FileAlreadyExistsException e) {
            throw e;
        } catch (FileSystemException | UnsupportedOperationException e) {
            Assumptions.assumeFalse(System.getProperty("os.name").startsWith("Windows"),
                    "シンボリックリンクを作れない環境(Windows の権限)");
            throw e;
        }
    }
}
