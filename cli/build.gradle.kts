dependencies {
    // バージョンをそろえるためだけに BOM を使う。Spring には依存しない。
    implementation(platform(libs.spring.boot.bom))
    implementation("org.jspecify:jspecify")
    implementation(libs.picocli)
    implementation("tools.jackson.core:jackson-databind")

    testImplementation("org.junit.jupiter:junit-jupiter")
    testImplementation("org.assertj:assertj-core")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
}

// 依存を含む、単独で実行できる jar にする。
tasks.jar {
    manifest {
        attributes("Main-Class" to "cherry.sidedoor.cli.SidedoorCli")
    }
    from(configurations.runtimeClasspath.map { files -> files.map { if (it.isDirectory) it else zipTree(it) } })
    exclude("META-INF/*.SF", "META-INF/*.DSA", "META-INF/*.RSA", "META-INF/versions/*/module-info.class", "module-info.class")
    duplicatesStrategy = DuplicatesStrategy.EXCLUDE
}
