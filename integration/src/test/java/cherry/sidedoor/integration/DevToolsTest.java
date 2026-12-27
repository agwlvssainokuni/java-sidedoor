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

import java.io.File;
import java.io.IOException;
import java.net.URI;
import java.net.URISyntaxException;
import java.nio.file.FileSystem;
import java.nio.file.FileSystems;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import org.awaitility.Awaitility;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.util.FileSystemUtils;

import cherry.sidedoor.integration.ApiClient.Response;
import cherry.sidedoor.integration.app.IntegrationApplication;
import cherry.sidedoor.integration.app.domain.Product;
import cherry.sidedoor.integration.app.domain.ProductRepository;
import cherry.sidedoor.integration.app.service.ReportService;
import cherry.sidedoor.script.ScriptEvaluator;
import cherry.sidedoor.stub.StubRegistry;

/**
 * DevTools のあるアプリを実プロセスで動かす。
 *
 * <p>テストの中では DevTools の再起動が働かない。また、再起動用のクラスローダーに載るのはディレクトリで渡したクラスだけなので、
 * アプリのクラスを一時ディレクトリへ写して渡す。
 */
class DevToolsTest {

    /** core の渡し方。 */
    enum Core {

        /** 利用者の通常の形。再起動用のクラスローダーの親に載る。 */
        JAR("AppClassLoader"),

        /** core を同じ IDE のプロジェクトで開いたときなど。アプリと同じく、再起動用のクラスローダーに載る。 */
        DIRECTORY("RestartClassLoader");

        private final String classLoader;

        Core(String classLoader) {
            this.classLoader = classLoader;
        }
    }

    /** 書き換えると再起動が1度だけ起きるファイル。クラスを書いている途中で再起動しないようにする。 */
    private static final String TRIGGER = "restart.trigger";

    private static final String PROCESS_MAIN = "cherry/sidedoor/integration/ProcessMain.class";

    private static final String GREETING = "cherry.sidedoor.integration.app.service.Greeting";

    @TempDir
    private Path directory;

    /** アプリのクラスを置くディレクトリ。 */
    private Path classes;

    private AppProcess app;

    @BeforeEach
    void prepareClasses() throws Exception {
        classes = Files.createDirectory(directory.resolve("classes"));
        Files.writeString(classes.resolve(TRIGGER), "0");
        copyClasses(ProcessMain.class, PROCESS_MAIN, classes);
    }

    @AfterEach
    void stop() throws IOException {
        // 一時ディレクトリを消す前に止める(Windows では使用中のファイルを消せない)。
        if (app != null) {
            app.close();
        }
    }

    @ParameterizedTest
    @EnumSource
    void 再起動用のクラスローダーのクラスで動き再起動の後は新しいクラスで動く(Core core) throws Exception {
        copyClasses(ProcessMain.class, "cherry/sidedoor/integration/app", classes);
        compileGreeting("String first", "\"Hello, \" + name.first()");
        Path stubs = Files.createDirectories(directory.resolve("stubs").resolve(ProductRepository.class.getName()));
        Files.writeString(stubs.resolve("count().js"), "99");

        start(core, IntegrationApplication.class.getName(), "--app.stub-directory=" + stubs.getParent());
        assertClassLoaders(core);
        assertInvocation();
        assertStub();
        // 起動時に一括登録したスタブ。
        assertReturned(ProductRepository.class.getName(), "count()", null, "99");
        assertReturned(GREETING, "greet", "[{first: 'Alice'}]", "Hello, Alice");

        compileGreeting("String first, String last", "\"Hi, \" + name.first() + ' ' + name.last()");
        restart();
        assertReturned(GREETING, "greet", "[{first: 'Alice', last: 'Smith'}]", "Hi, Alice Smith");
        // API で登録したスタブは消え、起動時の一括登録は再び行われる。
        assertThat(client().get("/sidedoor/v1/stubs").json().at("/stubs").valueStream()
                .map(stub -> stub.get("method").stringValue())).containsExactly("count()");
        assertClassLoaders(core);
        assertInvocation();
        assertStub();
    }

    /** リポジトリを持たないアプリ。Spring Data は、静的なキャッシュに古いクラスを残すので使わない。 */
    private static final String SMALL_APPLICATION = """
            package small;

            import java.util.concurrent.CompletableFuture;
            import java.util.concurrent.ForkJoinPool;

            import org.aspectj.lang.ProceedingJoinPoint;
            import org.aspectj.lang.annotation.Around;
            import org.aspectj.lang.annotation.Aspect;
            import org.springframework.boot.SpringApplication;
            import org.springframework.boot.autoconfigure.SpringBootApplication;
            import org.springframework.context.annotation.Bean;
            import org.springframework.security.config.annotation.web.builders.HttpSecurity;
            import org.springframework.security.web.SecurityFilterChain;
            import org.springframework.stereotype.Component;
            import org.springframework.stereotype.Service;

            import cherry.sidedoor.stub.StubInterception;

            @SpringBootApplication
            public class SmallApplication {

                public static void main(String[] args) {
                    SpringApplication.run(SmallApplication.class, args);
                }

                @Bean
                SecurityFilterChain securityFilterChain(HttpSecurity http) {
                    return http.authorizeHttpRequests(authorize -> authorize.anyRequest().permitAll())
                            .csrf(csrf -> csrf.disable()).build();
                }

                public record Item(String name) {
                }

                @Service
                public static class Items {

                    public Item find(Item item) {
                        return item;
                    }
                }

                @Service
                public static class Caller {

                    private final Items items;

                    Caller(Items items) {
                        this.items = items;
                    }

                    public Item call(Item item) {
                        return CompletableFuture.supplyAsync(() -> items.find(item), ForkJoinPool.commonPool()).join();
                    }
                }

                @Aspect
                @Component
                public static class StubAspect {

                    private final StubInterception stubs;

                    StubAspect(StubInterception stubs) {
                        this.stubs = stubs;
                    }

                    @Around("execution(* small.SmallApplication.Items.*(..))")
                    public Object around(ProceedingJoinPoint pjp) throws Throwable {
                        return stubs.around(pjp);
                    }
                }
            }
            """;

    private static final String SMALL = "small.SmallApplication";

    /** 使わなくなったものを回収してから、残っているインスタンスを数える、JVM の診断の結果。 */
    private static final String HISTOGRAM = """
            const Name = Java.type('javax.management.ObjectName');
            const server = Java.type('java.lang.management.ManagementFactory').getPlatformMBeanServer();
            [server.invoke(new Name('com.sun.management:type=DiagnosticCommand'), 'gcClassHistogram',
                [Java.to([], 'java.lang.String[]')], ['[Ljava.lang.String;'])]
            """;

    @Test
    void 再起動を繰り返しても古いものが残り続けない() throws Exception {
        Compiler.compile(classes, SMALL, SMALL_APPLICATION);
        start(Core.JAR, SMALL);
        useScripts();
        for (int i = 0; i < 4; i++) {
            restart();
            useScripts();
        }
        // 今の世代のほかに残るのは、直前の世代の Engine と、最初の世代のクラスローダー(DevTools によらず、Spring Boot の
        // シャットダウンフックのスレッドが持つ)だけ。
        Awaitility.await().atMost(Duration.ofMinutes(1)).untilAsserted(() -> {
            String histogram = client().invoke("java.lang.String", "valueOf(Object)", HISTOGRAM).text("/value");
            assertThat(instances(histogram, ScriptEvaluator.class.getName())).isEqualTo(1);
            assertThat(instances(histogram, "com.oracle.truffle.polyglot.PolyglotEngineImpl")).isBetween(1, 2);
            assertThat(instances(histogram, "com.oracle.truffle.polyglot.PolyglotContextImpl")).isBetween(1, 10);
            assertThat(instances(histogram,
                    "org.springframework.boot.devtools.restart.classloader.RestartClassLoader")).isBetween(1, 3);
        });
    }

    /** 要求を処理するスレッドと、再起動しても使われ続ける共通の ForkJoinPool のスレッドの両方で評価する。 */
    private void useScripts() {
        assertReturned(SMALL + "$Caller", "call", "[{name: 'a'}].map(item => item)", "{\n  \"name\" : \"a\"\n}");
        assertThat(client().putStub(SMALL + "$Items", "find", "({name: arg0.name() + Java.type('" + SMALL
                + "').class.getSimpleName()})").status()).isEqualTo(200);
        assertThat(client().invoke(SMALL + "$Caller", "call", "[{name: 'a'}]").text("/value/name"))
                .isEqualTo("aSmallApplication");
    }

    private static int instances(String histogram, String className) {
        return Pattern.compile("\\d+:\\s+(\\d+)\\s+\\d+\\s+" + Pattern.quote(className) + "(\\s|$)").matcher(histogram)
                .results().mapToInt(result -> Integer.parseInt(result.group(1))).sum();
    }

    private void start(Core core, String mainClass, String... arguments) throws Exception {
        // 変更に気付くまでの間を縮める(既定は、1秒ごとに見て、0.4秒動きがなければ再起動する)。
        app = AppProcess.start(directory, classpath(core), mainClass, Stream.concat(
                Stream.of("--spring.devtools.restart.trigger-file=" + TRIGGER,
                        "--spring.devtools.restart.poll-interval=200ms",
                        "--spring.devtools.restart.quiet-period=100ms"), Stream.of(arguments))
                .toArray(String[]::new));
    }

    private void restart() throws IOException {
        int starts = app.starts();
        // トリガーファイルだけを書き換えても再起動しないので、クラスも変わったことにする。
        Files.setLastModifiedTime(classes.resolve(PROCESS_MAIN), FileTime.from(Instant.now()));
        Files.writeString(classes.resolve(TRIGGER), String.valueOf(starts));
        app.awaitStarts(starts + 1);
    }

    private void assertClassLoaders(Core core) {
        String script = "[Java.type('%s').class.getClassLoader().getClass().getSimpleName()]";
        assertReturned("java.lang.String", "valueOf(Object)", script.formatted(Product.class.getName()),
                "RestartClassLoader");
        assertReturned("java.lang.String", "valueOf(Object)", script.formatted(StubRegistry.class.getName()),
                core.classLoader);
    }

    /** {@code className} の解決、{@code Java.type}、オブジェクトリテラルからの変換。 */
    private void assertInvocation() {
        String product = Product.class.getName();
        Response saved = client().invoke(ProductRepository.class, "saveAll",
                "[[{code: 'A1', name: 'apple'}, {code: 'A2', name: 'avocado'}]]");
        assertThat(saved.text("/outcome")).as(saved.body()).isEqualTo("RETURNED");
        Response one = client().invoke(ProductRepository.class, "save",
                "[new (Java.type('" + product + "'))('B1', 'banana', null)]");
        assertThat(one.text("/type")).as(one.body()).isEqualTo(product);
        assertReturned(ReportService.class.getName(), "names", "[['av', 'ban']]", "avocado", "banana");
    }

    /** 共通の ForkJoinPool のスレッドから呼ばれるスタブ。コンテキストクラスローダーでは、再起動用のクラスは見えない。 */
    private void assertStub() {
        Response put = client().putStub(ProductRepository.class, "findByNameContainingOrderByCode", """
                const thread = Java.type('java.lang.Thread').currentThread().getName();
                const Product = Java.type('%s');
                [{name: arg0}, new Product('', thread.replace(/-worker.*/, ''), null)]
                """.formatted(Product.class.getName()));
        assertThat(put.status()).as(put.body()).isEqualTo(200);
        assertReturned(ReportService.class.getName(), "names", "[['x']]", "x", "ForkJoinPool.commonPool");
    }

    private void assertReturned(String className, String method, String script, String... expected) {
        Response response = client().invoke(className, method, script);
        assertThat(response.text("/outcome")).as(response.body()).isEqualTo("RETURNED");
        String values = String.join("\", \"", expected);
        assertThat(response.text("/text")).isIn(expected[0], "\"" + values + "\"", "[ \"" + values + "\" ]");
    }

    private ApiClient client() {
        return new ApiClient(app.port());
    }

    private void compileGreeting(String components, String expression) throws IOException {
        Compiler.compile(classes, GREETING, """
                package cherry.sidedoor.integration.app.service;

                @org.springframework.stereotype.Service
                public class Greeting {

                    public record Name(%s) {
                    }

                    public String greet(Name name) {
                        return %s;
                    }
                }
                """.formatted(components, expression));
    }

    /** テスト自身のクラスパスから、アプリと core のクラスの場所だけを置き換える。 */
    private List<Path> classpath(Core core) throws IOException, URISyntaxException {
        Path testClasses = location(ProcessMain.class);
        Path coreLocation = location(StubRegistry.class);
        Path coreClasses = coreLocation;
        if (core == Core.DIRECTORY) {
            coreClasses = Files.createDirectory(directory.resolve("core"));
            copyClasses(StubRegistry.class, "", coreClasses);
        }
        Path replaced = coreClasses;
        return Stream.concat(Stream.of(classes),
                Stream.of(System.getProperty("java.class.path").split(File.pathSeparator)).map(Path::of)
                        .filter(path -> !path.equals(testClasses))
                        .map(path -> path.equals(coreLocation) ? replaced : path))
                .toList();
    }

    private static Path location(Class<?> type) throws URISyntaxException {
        return Path.of(type.getProtectionDomain().getCodeSource().getLocation().toURI());
    }

    /** jar またはディレクトリから、クラスのファイルを写す。 */
    private static void copyClasses(Class<?> source, String path, Path target) throws IOException, URISyntaxException {
        Path location = location(source);
        if (Files.isDirectory(location)) {
            copy(location.resolve(path), target.resolve(path));
        } else {
            try (FileSystem jar = FileSystems.newFileSystem(URI.create("jar:" + location.toUri()), Map.of())) {
                copy(jar.getPath("/" + path), target.resolve(path));
            }
        }
    }

    private static void copy(Path source, Path target) throws IOException {
        Files.createDirectories(target.getParent());
        FileSystemUtils.copyRecursively(source, target);
    }
}
