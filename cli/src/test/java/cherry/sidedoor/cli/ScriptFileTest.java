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

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class ScriptFileTest {

    @TempDir
    Path tmp;

    private Path write(String rel, String text) throws IOException {
        Path p = tmp.resolve(rel);
        Files.createDirectories(p.getParent());
        Files.writeString(p, text);
        return p;
    }

    @Test
    void 親ディレクトリ名がクラス名_js以外を除いたファイル名がメソッド() throws IOException {
        write("a.b.Svc/add(int,int).js", "1");
        write("a.b.Svc/note.txt", "x");
        write("a.b.Svc/sub.js/inner.js", "1");
        write("deep/er/a.b.Other/run.js", "1");
        List<ScriptFile> files = ScriptFile.collect(List.of(tmp));
        assertThat(files).extracting(ScriptFile::className, ScriptFile::method).containsExactly(
                org.assertj.core.groups.Tuple.tuple("a.b.Svc", "add(int,int)"),
                org.assertj.core.groups.Tuple.tuple("sub.js", "inner"),
                org.assertj.core.groups.Tuple.tuple("a.b.Other", "run"));
    }

    @Test
    void ファイル名のアットマークの後は名前() {
        ScriptFile named = ScriptFile.of(Path.of("a.Svc/m(int)@注文 A@1.js"));
        assertThat(named.method()).isEqualTo("m(int)");
        assertThat(named.name()).isEqualTo("注文 A@1");
        assertThat(Target.named("m(java.lang.Integer)", named.name())).isEqualTo("m(java.lang.Integer)@注文 A@1");
        assertThat(Target.named("m()", ScriptFile.of(Path.of("a.Svc/m.js")).name())).isEqualTo("m()");
        assertThat(ScriptFile.of(Path.of("a.Svc/m@.js")).method()).as("書き忘れ").isEqualTo("m@");
    }

    @Test
    void DIR直下のファイルは相対パスでも親ディレクトリ名を得る() {
        assertThat(ScriptFile.of(Path.of("./x.js")).className())
                .isEqualTo(Path.of("").toAbsolutePath().getFileName().toString());
        assertThat(ScriptFile.of(Path.of("x.js")).className())
                .isEqualTo(Path.of("").toAbsolutePath().getFileName().toString());
        assertThat(ScriptFile.of(Path.of("a/../x.js")).method()).isEqualTo("x");
    }

    @Test
    void bean指定は先頭のコメントと空行の範囲だけ() {
        assertThat(ScriptFile.beanName("// @bean: foo\n1")).isEqualTo("foo");
        assertThat(ScriptFile.beanName("\n// memo\n//   @bean:  bar baz  \n1")).isEqualTo("bar baz");
        assertThat(ScriptFile.beanName("1\n// @bean: foo")).isNull();
        assertThat(ScriptFile.beanName("var a = 1; // @bean: foo")).isNull();
        assertThat(ScriptFile.beanName("// @bean:\n1")).isNull();
        assertThat(ScriptFile.beanName("// @bean: a\n// @bean: b")).isEqualTo("a");
    }

    @Test
    void BOMを除き_不正なutf8は例外() throws IOException {
        Path bom = tmp.resolve("bom.js");
        Files.write(bom, "﻿// @bean: x\n1".getBytes(StandardCharsets.UTF_8));
        assertThat(ScriptFile.read(bom)).isEqualTo("// @bean: x\n1");
        Path bad = tmp.resolve("bad.js");
        Files.write(bad, new byte[] { 'a', (byte) 0xff, (byte) 0xfe });
        assertThatThrownBy(() -> ScriptFile.read(bad)).isInstanceOf(IOException.class).hasMessageContaining("UTF-8");
    }
}
