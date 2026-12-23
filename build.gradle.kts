plugins {
    alias(libs.plugins.spring.boot) apply false
}

subprojects {
    apply(plugin = "java")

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
        options.compilerArgs.addAll(listOf("-parameters", "-Xlint:all,-processing,-classfile"))
    }

    tasks.withType<Test>().configureEach {
        useJUnitPlatform()
        // GraalVM のインタプリタ実行の警告を抑止する。
        systemProperty("polyglot.engine.WarnInterpreterOnly", "false")
        jvmArgs("--enable-native-access=ALL-UNNAMED", "--sun-misc-unsafe-memory-access=allow", "-XX:+EnableDynamicAgentLoading", "-Xshare:off")
    }
}
