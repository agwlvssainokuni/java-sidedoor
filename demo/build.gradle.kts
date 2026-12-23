plugins {
    alias(libs.plugins.spring.boot)
}

dependencies {
    implementation(platform(libs.spring.boot.bom))
    implementation(project(":core"))
    implementation("org.springframework.boot:spring-boot-starter-web")
    implementation("org.springframework.boot:spring-boot-starter-aspectj")

    testImplementation("org.springframework.boot:spring-boot-starter-test")
    testImplementation("org.springframework.boot:spring-boot-starter-webmvc-test")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
}

// 実行可能 jar だけを作る。
tasks.jar {
    enabled = false
}

// GraalVM(Truffle)がネイティブアクセスと Unsafe を使うことの警告を抑止する。
tasks.bootRun {
    jvmArgs("--enable-native-access=ALL-UNNAMED", "--sun-misc-unsafe-memory-access=allow")
}

// Unsafe の警告はマニフェストでは抑止できない。

tasks.bootJar {
    manifest {
        attributes("Enable-Native-Access" to "ALL-UNNAMED")
    }
}

tasks.test {
    // Mockito のエージェントの読込みに伴う、クラスデータ共有の警告を抑止する。
    jvmArgs("-Xshare:off")
}
