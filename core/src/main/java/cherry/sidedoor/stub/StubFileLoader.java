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
import java.nio.charset.CharacterCodingException;
import java.nio.file.FileVisitOption;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.NotDirectoryException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import cherry.sidedoor.AuditLog;
import cherry.sidedoor.ErrorCode;
import cherry.sidedoor.SidedoorException;

/** {@code <クラス名>/<メソッドの指定>.js} か {@code <メソッドの指定>@<スタブの名前>.js} に置いたスクリプトを、スタブとして一括登録する。 */
public class StubFileLoader {

    private static final Logger LOG = LoggerFactory.getLogger(StubFileLoader.class);

    private static final String SUFFIX = ".js";

    /** 読めなかった文字は、どれもこの文字になる。 */
    private static final char UNREADABLE = '\uFFFD';

    private final StubRegistry registry;

    public StubFileLoader(StubRegistry registry) {
        this.registry = registry;
    }

    /**
     * ディレクトリを再帰的に走査し、パスの辞書順に登録する。シンボリックリンクはたどる。登録できないファイルがあっても、残りを続ける。
     *
     * <p>同じスタブを指すファイルが複数あれば、後のもので置き換えたうえで、後のものを失敗とする。
     *
     * @return ファイルごとの結果
     * @throws IOException ディレクトリがない、リンクが循環しているなど、走査できないとき
     */
    public List<StubFileResult> load(Path directory) throws IOException {
        Map<List<String>, Path> registered = new HashMap<>();
        List<StubFileResult> results = new ArrayList<>();
        for (Path file : scan(directory)) {
            results.add(register(file, registered));
        }
        LOG.info("スタブを一括登録しました: directory={} total={} ng={}", directory, results.size(),
                results.stream().filter(result -> !result.succeeded()).count());
        return List.copyOf(results);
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

    /** @param registered この回に登録したスタブと、そのファイル。登録したら加える */
    private StubFileResult register(Path file, Map<List<String>, Path> registered) {
        // "." のように名前のないディレクトリを渡されても、親ディレクトリ名が分かるようにする。
        Path parent = file.toAbsolutePath().normalize().getParent();
        String className = parent == null || parent.getFileName() == null ? "" : parent.getFileName().toString();
        String fileName = file.getFileName().toString();
        String specification = fileName.substring(0, fileName.length() - SUFFIX.length());
        StubFileName parsed = StubFileName.parse(specification);
        Throwable error = null;
        Path replaced = null;
        try {
            if ((className + specification).indexOf(UNREADABLE) >= 0) {
                throw new SidedoorException(ErrorCode.INVALID_REQUEST,
                        "ファイル名を読めません。文字コードの設定(LC_ALL など)を UTF-8 にしてください");
            }
            Stub stub = registry.register(className, parsed.method(), parsed.name(), read(file));
            replaced = registered.put(List.of(stub.className(), stub.notation(), stub.name()), file);
            if (stub.ineffective() != null) {
                LOG.warn("スタブは効かない見込みです: {}: {}", file, stub.ineffective());
            }
        } catch (IOException | RuntimeException | LinkageError e) {
            error = e;
            LOG.warn("スタブを登録できません: {}: {}", file, describe(e));
            LOG.debug("登録に失敗した原因: {}", file, e);
        }
        AuditLog.record("STUB_PUT", className, specification, result(error), file.toString(), null);
        if (replaced != null) {
            // 登録はできているので、監査ログには成功として残す。
            error = new SidedoorException(ErrorCode.INVALID_REQUEST,
                    "%s と同じスタブを指すので、置き換えました。どちらかを消してください".formatted(replaced));
            LOG.warn("スタブのファイルが重なっています: {}: {}", file, error.getMessage());
        }
        return new StubFileResult(file, className, parsed.method(), parsed.name(), error);
    }

    private static String read(Path file) throws IOException {
        try {
            return Files.readString(file);
        } catch (CharacterCodingException e) {
            throw new SidedoorException(ErrorCode.INVALID_REQUEST, "UTF-8 として読み込めません", e);
        }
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
