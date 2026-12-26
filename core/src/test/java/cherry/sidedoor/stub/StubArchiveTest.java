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

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.context.support.StaticApplicationContext;

import cherry.sidedoor.resolve.ClassResolver;
import cherry.sidedoor.script.ScriptEvaluator;

class StubArchiveTest {

    static class Outer {

        static class Inner {

            String text(String a) {
                return a;
            }
        }
    }

    static class Target {

        int add(int a, int b) {
            return a + b;
        }

        long add(long a, long b) {
            return a + b;
        }

        String join(String[] items) {
            return String.join(",", items);
        }

        void same(Left.Same a) {
        }

        void same(Right.Same a) {
        }

        static class Left {

            static class Same {
            }
        }

        static class Right {

            static class Same {
            }
        }
    }

    private static final String TARGET = Target.class.getName();

    private static final String INNER = Outer.Inner.class.getName();

    @TempDir
    private Path root;

    private final StubRegistry registry = newRegistry();

    private StubRegistry newRegistry() {
        return new StubRegistry(new ClassResolver(getClass().getClassLoader()),
                new ScriptEvaluator(new StaticApplicationContext(), getClass().getClassLoader()));
    }

    private static List<String> names(byte[] zip) throws IOException {
        List<String> names = new ArrayList<>();
        try (ZipInputStream in = new ZipInputStream(new ByteArrayInputStream(zip), StandardCharsets.UTF_8)) {
            for (ZipEntry entry = in.getNextEntry(); entry != null; entry = in.getNextEntry()) {
                names.add(entry.getName());
            }
        }
        return names;
    }

    private static void unzip(byte[] zip, Path directory) throws IOException {
        try (ZipInputStream in = new ZipInputStream(new ByteArrayInputStream(zip), StandardCharsets.UTF_8)) {
            for (ZipEntry entry = in.getNextEntry(); entry != null; entry = in.getNextEntry()) {
                Path file = directory.resolve(entry.getName());
                Files.createDirectories(file.getParent());
                Files.write(file, in.readAllBytes());
            }
        }
    }

    @Test
    void 項目の名前はクラス名とメソッドの表記で重複するときだけ正規の表記になる() throws IOException {
        registry.register(TARGET, "add(int,int)", "1");
        registry.register(TARGET, "add(long,long)", "2");
        registry.register(TARGET, "join(java.lang.String[])", "'a'");
        registry.register(TARGET, "same(" + Target.Left.Same.class.getName() + ")", "null");
        registry.register(INNER, "text", "'b'");

        assertThat(names(StubArchive.create(registry.list(null)))).containsExactly(
                INNER + "/text(String).js",
                TARGET + "/add(int,int).js",
                TARGET + "/add(long,long).js",
                TARGET + "/join(String[]).js",
                TARGET + "/same(" + Target.Left.Same.class.getName() + ").js");
    }

    @Test
    void 名前のあるスタブの項目にはアットマークに続けて名前を付ける() throws IOException {
        registry.register(TARGET, "add(int,int)", "1");
        registry.register(TARGET, "add(int,int)", "A-001", "2");
        assertThat(names(StubArchive.create(registry.list(null)))).containsExactly(TARGET + "/add(int,int)@A-001.js",
                TARGET + "/add(int,int).js");
    }

    @Test
    void 項目の順は渡したスタブの順のままにする() throws IOException {
        registry.register(TARGET, "add(long,long)", "2");
        registry.register(TARGET, "add(int,int)", "1");
        List<Stub> reversed = new ArrayList<>(registry.list(null));
        Collections.reverse(reversed);

        assertThat(names(StubArchive.create(reversed))).containsExactly(TARGET + "/add(long,long).js",
                TARGET + "/add(int,int).js");
    }

    @Test
    void スタブがなければ項目のない正しいZIPになる() throws IOException {
        byte[] zip = StubArchive.create(List.of());

        assertThat(names(zip)).isEmpty();
    }

    @Test
    void 展開してStubFileLoaderで読み込むと同じスタブになる() throws IOException {
        registry.register(TARGET, "add(int,int)", "// 整数\r\n1\r\n");
        registry.register(TARGET, "add(long,long)", "2\n");
        registry.register(TARGET, "join(java.lang.String[])", "// あいう\r\n'えお'\r\n");
        registry.register(TARGET, "same(" + Target.Left.Same.class.getName() + ")", "null");
        registry.register(TARGET, "same(" + Target.Right.Same.class.getName() + ")", "null");
        registry.register(INNER, "text", "'日本語' + args[0]");
        registry.register(INNER, "text", "注文 A-001", "'名前つき'");

        unzip(StubArchive.create(registry.list(null)), root);
        StubRegistry loaded = newRegistry();
        List<StubFileResult> results = new StubFileLoader(loaded).load(root);

        assertThat(results).hasSize(7).allMatch(StubFileResult::succeeded);
        assertThat(loaded.list(null)).hasSameSizeAs(registry.list(null));
        List<Stub> expected = registry.list(null);
        List<Stub> actual = loaded.list(null);
        for (int i = 0; i < expected.size(); i++) {
            assertThat(actual.get(i).className()).isEqualTo(expected.get(i).className());
            assertThat(actual.get(i).notation()).isEqualTo(expected.get(i).notation());
            assertThat(actual.get(i).name()).isEqualTo(expected.get(i).name());
            assertThat(actual.get(i).script()).isEqualTo(expected.get(i).script());
        }
    }
}
