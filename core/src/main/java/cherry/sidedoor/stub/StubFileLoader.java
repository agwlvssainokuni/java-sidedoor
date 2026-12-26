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
import java.io.UncheckedIOException;
import java.nio.file.FileVisitOption;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.NotDirectoryException;
import java.nio.file.Path;
import java.util.List;
import java.util.stream.Stream;

import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import cherry.sidedoor.AuditLog;
import cherry.sidedoor.SidedoorException;

/** {@code <クラス名>/<メソッドの指定>.js} か {@code <メソッドの指定>@<スタブの名前>.js} に置いたスクリプトを、スタブとして一括登録する。 */
public class StubFileLoader {

    private static final Logger LOG = LoggerFactory.getLogger(StubFileLoader.class);

    private static final String SUFFIX = ".js";

    private final StubRegistry registry;

    public StubFileLoader(StubRegistry registry) {
        this.registry = registry;
    }

    /**
     * ディレクトリを再帰的に走査し、パスの辞書順に登録する。シンボリックリンクはたどる。登録できないファイルがあっても、残りを続ける。
     *
     * @return ファイルごとの結果
     * @throws IOException ディレクトリがない、リンクが循環しているなど、走査できないとき
     */
    public List<StubFileResult> load(Path directory) throws IOException {
        List<StubFileResult> results = scan(directory).stream().map(this::register).toList();
        LOG.info("スタブを一括登録しました: directory={} total={} ng={}", directory, results.size(),
                results.stream().filter(result -> !result.succeeded()).count());
        return results;
    }

    private static List<Path> scan(Path directory) throws IOException {
        if (!Files.isDirectory(directory)) {
            throw Files.exists(directory) ? new NotDirectoryException(directory.toString())
                    : new NoSuchFileException(directory.toString());
        }
        try (Stream<Path> files = Files.walk(directory, FileVisitOption.FOLLOW_LINKS)) {
            return files.filter(file -> file.getFileName().toString().endsWith(SUFFIX) && Files.isRegularFile(file))
                    .sorted().toList();
        } catch (UncheckedIOException e) {
            throw e.getCause();
        }
    }

    private StubFileResult register(Path file) {
        // "." のように名前のないディレクトリを渡されても、親ディレクトリ名が分かるようにする。
        Path parent = file.toAbsolutePath().normalize().getParent();
        String className = parent == null || parent.getFileName() == null ? "" : parent.getFileName().toString();
        String fileName = file.getFileName().toString();
        String specification = fileName.substring(0, fileName.length() - SUFFIX.length());
        StubFileName parsed = StubFileName.parse(specification);
        Throwable error = null;
        try {
            registry.register(className, parsed.method(), parsed.name(), Files.readString(file));
        } catch (IOException | RuntimeException | LinkageError e) {
            error = e;
            LOG.warn("スタブを登録できません: {}: {}", file, describe(e));
            LOG.debug("登録に失敗した原因: {}", file, e);
        }
        AuditLog.record("STUB_PUT", className, specification, result(error), file.toString(), null);
        return new StubFileResult(file, className, parsed.method(), parsed.name(), error);
    }

    private static String describe(Throwable e) {
        return e instanceof SidedoorException s ? s.code() + ": " + s.getMessage() : e.toString();
    }

    private static String result(@Nullable Throwable error) {
        if (error == null) {
            return "OK";
        }
        return error instanceof SidedoorException e ? e.code().name() : error.getClass().getName();
    }
}
