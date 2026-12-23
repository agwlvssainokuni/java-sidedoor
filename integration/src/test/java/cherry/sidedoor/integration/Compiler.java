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

package cherry.sidedoor.integration;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import javax.tools.ToolProvider;

import org.springframework.util.FileSystemUtils;

/** 開発者が IDE でソースを直したときのように、テストの中でクラスをコンパイルする。 */
final class Compiler {

    private Compiler() {
    }

    /** コンパイルし、できたクラスを {@code classes} へ入れる(あれば置き換える)。 */
    static void compile(Path classes, String className, String source) throws IOException {
        Path work = Files.createTempDirectory(classes.toAbsolutePath().getParent(), "compile");
        Path sourceFile = work.resolve("src").resolve(className.replace('.', '/') + ".java");
        Files.createDirectories(sourceFile.getParent());
        Files.writeString(sourceFile, source);
        Path output = Files.createDirectories(work.resolve("classes"));
        int result = ToolProvider.getSystemJavaCompiler().run(null, null, null, "-proc:none", "-parameters",
                "-encoding", "UTF-8", "-cp", System.getProperty("java.class.path"), "-d", output.toString(),
                sourceFile.toString());
        assertThat(result).as(source).isZero();
        FileSystemUtils.copyRecursively(output, classes);
    }
}
