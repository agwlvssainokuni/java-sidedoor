import net.ltgt.gradle.errorprone.errorprone

plugins {
    alias(libs.plugins.spring.boot) apply false
    alias(libs.plugins.errorprone) apply false
}

// subprojects の中では別のプロジェクトのカタログを指すため、ここで取り出しておく。
val errorproneCore = libs.errorprone.core
val nullaway = libs.nullaway

subprojects {
    apply(plugin = "java")
    apply(plugin = "net.ltgt.errorprone")

    group = "cherry.sidedoor"
    version = "0.1.0-SNAPSHOT"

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
        manifest {
            attributes("Implementation-Version" to project.version)
        }
    }

    tasks.withType<JavaCompile>().configureEach {
        options.encoding = "UTF-8"
        // -parameters: Spring がパラメータ名を実行時に使うため。
        options.compilerArgs.addAll(listOf("-parameters", "-Xlint:all,-processing,-classfile", "-Werror"))
        options.errorprone.error("NullAway")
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
        jvmArgs("--enable-native-access=ALL-UNNAMED", "--sun-misc-unsafe-memory-access=allow", "-XX:+EnableDynamicAgentLoading", "-Xshare:off")
    }
}
