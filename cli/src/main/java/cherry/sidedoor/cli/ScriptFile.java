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

package cherry.sidedoor.cli;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileVisitOption;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import org.jspecify.annotations.Nullable;

/**
 * スクリプトファイル(`<クラス名>/<メソッド指定>.js` か `<クラス名>/<メソッド指定>@<名前>.js`)。
 * 妥当性は判断せず、そのまま API へ送ってサーバに任せる。
 *
 * @param name 同じメソッドのほかのファイルと区別する名前。なければ空文字
 */
record ScriptFile(Path path, String className, String method, String name) {

    private static final String SUFFIX = ".js";
    private static final Pattern BEAN = Pattern.compile("^//\\s*@bean:(.*)$");

    /** 各 DIR を再帰的に走査し、DIR ごとにパス順で返す。 */
    static List<ScriptFile> collect(List<Path> dirs) throws IOException {
        List<ScriptFile> result = new ArrayList<>();
        for (Path dir : dirs) {
            // リンクはたどる。循環などで走査できなければ UncheckedIOException になる
            try (Stream<Path> walk = Files.walk(dir, FileVisitOption.FOLLOW_LINKS)) {
                walk.filter(p -> p.getFileName().toString().endsWith(SUFFIX) && Files.isRegularFile(p))
                        .sorted()
                        .forEach(p -> result.add(of(p)));
            } catch (UncheckedIOException e) {
                throw e.getCause();
            }
        }
        return result;
    }

    static ScriptFile of(Path path) {
        String name = path.getFileName().toString();
        // DIR が "." や相対パスでも親ディレクトリ名が得られるよう、絶対パスにしてから親をたどる
        Path parent = path.toAbsolutePath().normalize().getParent();
        String className = parent == null || parent.getFileName() == null ? "" : parent.getFileName().toString();
        String specification = name.substring(0, name.length() - SUFFIX.length());
        // @ は、メソッドの指定に現れない。後に何もなければ、書き忘れとみて、メソッドの指定の誤りになるよう、分けない。
        int at = specification.indexOf('@');
        return at < 0 || at == specification.length() - 1 ? new ScriptFile(path, className, specification, "")
                : new ScriptFile(path, className, specification.substring(0, at), specification.substring(at + 1));
    }

    /** 読めなかった文字のある名前か。文字コードの設定が合わないと、違う名前が、どれも同じ文字の並びになる。 */
    boolean garbled() {
        return (className + method + name).indexOf('\uFFFD') >= 0;
    }

    /** 名前があれば、{@code @名前} を付ける。 */
    String named(String method) {
        return name.isEmpty() ? method : method + "@" + name;
    }

    /** UTF-8 として厳密に読む(不正なバイト列は例外)。先頭の BOM は除く。 */
    static String read(Path path) throws IOException {
        byte[] bytes = Files.readAllBytes(path);
        String text;
        try {
            text = StandardCharsets.UTF_8.newDecoder()
                    .onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT)
                    .decode(ByteBuffer.wrap(bytes)).toString();
        } catch (CharacterCodingException e) {
            throw new IOException("UTF-8 として読み込めません");
        }
        return !text.isEmpty() && text.charAt(0) == '﻿' ? text.substring(1) : text;
    }

    /** 先頭から続くコメント行・空行の範囲にある {@code // @bean: 名前}。なければ null。 */
    static @Nullable String beanName(String content) {
        for (String line : content.lines().toList()) {
            String s = line.strip();
            if (s.isEmpty()) {
                continue;
            }
            if (!s.startsWith("//")) {
                return null;
            }
            Matcher m = BEAN.matcher(s);
            if (m.matches() && !m.group(1).isBlank()) {
                return m.group(1).strip();
            }
        }
        return null;
    }
}
