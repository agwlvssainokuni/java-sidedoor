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

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;
import static org.assertj.core.api.Assertions.tuple;

import java.io.IOException;
import java.nio.charset.CharacterCodingException;
import java.nio.file.FileSystemLoopException;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.NotDirectoryException;
import java.nio.file.Path;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.context.support.StaticApplicationContext;

import cherry.sidedoor.ErrorCode;
import cherry.sidedoor.SidedoorException;
import cherry.sidedoor.resolve.ClassResolver;
import cherry.sidedoor.script.ScriptEvaluator;

class StubFileLoaderTest {

    static class Target {

        String text(String a) {
            return a;
        }

        int number(int a) {
            return a;
        }

        int number(Integer a) {
            return a;
        }
    }

    private static final String NAME = Target.class.getName();

    @TempDir
    private Path root;

    private final StubRegistry registry = new StubRegistry(new ClassResolver(getClass().getClassLoader()),
            new ScriptEvaluator(new StaticApplicationContext(), getClass().getClassLoader()));

    private final StubFileLoader loader = new StubFileLoader(registry);

    private Path write(String path, String content) throws IOException {
        Path file = root.resolve(path);
        Files.createDirectories(file.getParent());
        return Files.writeString(file, content);
    }

    @Test
    void 規約どおりのファイルをパスの順に登録する() throws IOException {
        Path text = write("b/" + NAME + "/text.js", "// @bean: 無視される\n'あ'");
        Path number = write("a/deep/" + NAME + "/number(int).js", "1");
        write(NAME + "/README.md", "無視される");
        Files.createDirectories(root.resolve(NAME + "/directory.js"));

        assertThat(loader.load(root)).containsExactly(
                new StubFileResult(number, NAME, "number(int)", "", null),
                new StubFileResult(text, NAME, "text", "", null));
        assertThat(registry.get(NAME, "text(String)").script()).isEqualTo("// @bean: 無視される\n'あ'");
        assertThat(registry.get(NAME, "number(int)").script()).isEqualTo("1");
    }

    @Test
    void 失敗したファイルがあっても残りを続ける() throws IOException {
        write("no.such.Type/run.js", "1");
        write(NAME + "/none.js", "1");
        write(NAME + "/number.js", "1");
        write(NAME + "/number(.js", "1");
        write(NAME + "/number(int).js", "var x = ;");
        write(NAME + "/number(Integer).js", " ");
        Files.write(root.resolve(NAME + "/broken.js"), new byte[] { '\'', (byte) 0x82, (byte) 0xa0, '\'' });
        write(NAME + "/text.js", "'ok'");
        write("root.js", "1");

        List<StubFileResult> results = loader.load(root);

        assertThat(results).hasSize(9).filteredOn(StubFileResult::succeeded).singleElement()
                .extracting(StubFileResult::method).isEqualTo("text");
        assertThat(results).filteredOn(result -> result.error() instanceof SidedoorException)
                .extracting(result -> ((SidedoorException) result.error()).code())
                .containsExactlyInAnyOrder(ErrorCode.CLASS_NOT_FOUND, ErrorCode.CLASS_NOT_FOUND,
                        ErrorCode.METHOD_NOT_FOUND, ErrorCode.METHOD_AMBIGUOUS, ErrorCode.INVALID_REQUEST,
                        ErrorCode.INVALID_REQUEST, ErrorCode.SCRIPT_ERROR);
        assertThat(results).filteredOn(result -> result.method().equals("broken")).singleElement()
                .extracting(StubFileResult::error).isInstanceOf(CharacterCodingException.class);
        assertThat(registry.list(null)).hasSize(1);
    }

    @Test
    void ファイル名のアットマークの後をスタブの名前にする() throws IOException {
        write(NAME + "/text.js", "'1'");
        write(NAME + "/text@A-001.js", "'2'");
        write(NAME + "/text(String)@b@c.js", "'3'");
        write(NAME + "/text@末尾 .js", "'4'");
        write(NAME + "/text@.js", "'5'");
        List<StubFileResult> results = loader.load(root);
        assertThat(results).filteredOn(StubFileResult::succeeded).extracting(StubFileResult::method, StubFileResult::name)
                .containsExactlyInAnyOrder(tuple("text", ""), tuple("text", "A-001"), tuple("text(String)", "b@c"));
        // 名前を書き忘れたものを、名前のないスタブとして上書きしない。
        assertThat(results).filteredOn(result -> !result.succeeded())
                .extracting(StubFileResult::method, StubFileResult::name)
                .containsExactlyInAnyOrder(tuple("text", "末尾 "), tuple("text@", ""));
        assertThat(registry.get(NAME, "text").script()).isEqualTo("'1'");
        assertThat(registry.list(null)).extracting(Stub::name).containsExactly("A-001", "b@c", "");
    }

    @Test
    void クラス名のディレクトリを直接指定できる() throws IOException {
        write(NAME + "/text.js", "'ok'");
        assertThat(loader.load(root.resolve(NAME).resolve("."))).singleElement()
                .satisfies(result -> assertThat(result.className()).isEqualTo(NAME))
                .satisfies(result -> assertThat(result.succeeded()).isTrue());
    }

    @Test
    void シンボリックリンクをたどる() throws IOException {
        Path script = write("real/" + NAME + "/text.js", "'ok'");
        Path directoryLink = Links.create(root.resolve("link"), root.resolve("real"));
        assertThat(loader.load(directoryLink)).singleElement().matches(StubFileResult::succeeded);

        Path classLink = root.resolve("a").resolve(NAME);
        Files.createDirectories(classLink.getParent());
        Links.create(classLink, script.getParent());
        assertThat(loader.load(root.resolve("a"))).singleElement().matches(StubFileResult::succeeded);

        Path fileLink = root.resolve("b").resolve(NAME).resolve("number(int).js");
        Files.createDirectories(fileLink.getParent());
        Links.create(fileLink, script);
        Links.create(fileLink.resolveSibling("broken.js"), root.resolve("none"));
        assertThat(loader.load(root.resolve("b"))).singleElement()
                .isEqualTo(new StubFileResult(fileLink, NAME, "number(int)", "", null));
    }

    @Test
    void シンボリックリンクが循環していれば例外になる() throws IOException {
        Links.create(root.resolve("loop"), root);
        assertThatExceptionOfType(FileSystemLoopException.class).isThrownBy(() -> loader.load(root));
    }

    @Test
    void 走査できなければ例外になる() throws IOException {
        assertThatExceptionOfType(NoSuchFileException.class).isThrownBy(() -> loader.load(root.resolve("none")));
        Path file = write("file.js", "1");
        assertThatExceptionOfType(NotDirectoryException.class).isThrownBy(() -> loader.load(file));
        assertThat(loader.load(Files.createDirectory(root.resolve("empty")))).isEmpty();
    }
}
