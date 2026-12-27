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

import com.diffplug.gradle.spotless.SpotlessExtension
import net.ltgt.gradle.errorprone.errorprone

plugins {
    // base: ルートにも check を置き、spotlessCheck をビルドに含めるため。
    base
    alias(libs.plugins.spring.boot) apply false
    alias(libs.plugins.errorprone) apply false
    alias(libs.plugins.spotless)
}

// ライセンスヘッダ(LICENSE の付録の定型文)。全プロジェクトで共有する。
val licenseHeader = listOf(
    "/*",
    " * Copyright \$YEAR agwlvssainokuni",
    " *",
    " * Licensed under the Apache License, Version 2.0 (the \"License\");",
    " * you may not use this file except in compliance with the License.",
    " * You may obtain a copy of the License at",
    " *",
    " *     http://www.apache.org/licenses/LICENSE-2.0",
    " *",
    " * Unless required by applicable law or agreed to in writing, software",
    " * distributed under the License is distributed on an \"AS IS\" BASIS,",
    " * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.",
    " * See the License for the specific language governing permissions and",
    " * limitations under the License.",
    " */",
    "",
).joinToString("\n", postfix = "\n")

// 本文の始まり。Spotless はこれより前をすべてヘッダとみなして置き換えるため、「ライセンスヘッダ以外の最初の行」とする。
// package や import などを目印にすると、その前に書いた説明のコメントが spotlessApply で消えてしまう。
val headerDelimiter = """(?!/\*\n \* Copyright )\S"""

// ヘッダの付与(spotlessApply)と検査(spotlessCheck。check に含まれる)だけを行い、コードの整形はしない。
// ルートでは、ルートの *.gradle.kts と、フロントエンド・e2e の TypeScript と CSS を扱う。
// 対象は具体的に書く(node_modules などを走査して遅くならないように)。
spotless {
    kotlinGradle {
        target("*.gradle.kts")
        licenseHeader(licenseHeader, headerDelimiter)
    }
    format("typescript") {
        target(
            fileTree("webconsole/frontend/src") {
                include("**/*.ts", "**/*.tsx", "**/*.css")
                exclude("**/node_modules/**")
            },
            fileTree("webconsole/frontend") { include("*.ts") },
            fileTree("e2e") {
                include("*.ts", "helpers/**/*.ts", "tests/**/*.ts")
            },
        )
        licenseHeader(licenseHeader, headerDelimiter)
    }
}

val licenseFile = layout.projectDirectory.file("LICENSE")

// subprojects の中では別のプロジェクトのカタログを指すため、ここで取り出しておく。
val errorproneCore = libs.errorprone.core
val nullaway = libs.nullaway

subprojects {
    apply(plugin = "java")
    apply(plugin = "net.ltgt.errorprone")
    apply(plugin = "com.diffplug.spotless")

    // Spotless の java は package-info.java を対象から外すので、別の format で対象にする。
    // kotlinGradle の対象は各モジュール直下に限る(frontend の node_modules を走査しないため)。
    configure<SpotlessExtension> {
        java {
            licenseHeader(licenseHeader, headerDelimiter)
        }
        format("javaPackageInfo") {
            target(fileTree("src") { include("**/package-info.java") })
            licenseHeader(licenseHeader, headerDelimiter)
        }
        kotlinGradle {
            target("*.gradle.kts")
            licenseHeader(licenseHeader, headerDelimiter)
        }
    }

    // 版は gradle.properties にある。
    group = "cherry.sidedoor"

    configure<BasePluginExtension> {
        archivesName = "java-sidedoor-${project.name}"
    }

    configure<JavaPluginExtension> {
        toolchain {
            languageVersion = JavaLanguageVersion.of(25)
        }
    }

    dependencies {
        "errorprone"(errorproneCore)
        "errorprone"(nullaway)
    }

    // 成果物名にバージョンを含めない(バージョンはマニフェストで分かる)。
    tasks.withType<Jar>().configureEach {
        archiveVersion = ""
        from(licenseFile) { into("META-INF") }
        manifest {
            attributes("Implementation-Version" to project.version)
        }
    }

    tasks.withType<JavaCompile>().configureEach {
        options.encoding = "UTF-8"
        // -parameters: Spring がパラメータ名を実行時に使うため。
        options.compilerArgs.addAll(listOf("-parameters", "-Xlint:all,-processing,-classfile", "-Werror"))
        options.errorprone.error("NullAway", "RemoveUnusedImports")
        options.errorprone.option("NullAway:OnlyNullMarked", "true")
        options.errorprone.option("NullAway:JSpecifyMode", "true")
    }

    // テストは異常系で意図して null を扱い、メソッド名を日本語で書くため、それぞれの検査から外す。
    tasks.named<JavaCompile>("compileTestJava") {
        options.errorprone.disable("NullAway", "UnicodeInCode")
    }

    tasks.withType<Test>().configureEach {
        useJUnitPlatform()
        // GraalVM のインタプリタ実行の警告を抑止する。
        systemProperty("polyglot.engine.WarnInterpreterOnly", "false")
        // テストのアプリを 127.0.0.1 だけで待ち受けさせる。macOS では、全アドレスで待ち受けると、別のプロセスが
        // 127.0.0.1 で使っているポートを割り当てられることがあり、localhost への要求がそのプロセスに届いてしまう。
        systemProperty("server.address", "127.0.0.1")
        // -Xshare:off は、Mockito のエージェントの読込みに伴う、クラスデータ共有の警告を抑止する。
        jvmArgs("--enable-native-access=ALL-UNNAMED", "--sun-misc-unsafe-memory-access=allow", "-XX:+EnableDynamicAgentLoading", "-Xshare:off")
    }
}
