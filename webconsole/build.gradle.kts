plugins {
    alias(libs.plugins.spring.boot)
}

dependencies {
    implementation(platform(libs.spring.boot.bom))
    implementation("org.springframework.boot:spring-boot-starter-web")
    implementation("org.springframework.boot:spring-boot-starter-security")

    testImplementation("org.springframework.boot:spring-boot-starter-test")
    testImplementation("org.springframework.boot:spring-boot-starter-webmvc-test")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
}

// 実行可能 jar だけを作る。
tasks.jar {
    enabled = false
}

// ---- 画面(frontend)のビルド ----
// 成果物は frontend/dist に出し、jar の static/ に取り込む。ソースの src/main/resources/static には何も生成しない。
val frontendDir = layout.projectDirectory.dir("frontend")
val npm = if (System.getProperty("os.name").lowercase().contains("windows")) "npm.cmd" else "npm"

val npmCi by tasks.registering(Exec::class) {
    description = "frontend の依存を package-lock.json どおりに導入する。"
    workingDir = frontendDir.asFile
    commandLine(npm, "ci", "--no-audit", "--no-fund")
    inputs.files(frontendDir.file("package.json"), frontendDir.file("package-lock.json"))
    outputs.dir(frontendDir.dir("node_modules"))
}

// ビルドとテストが共有する入力(ソースと設定)。
val frontendSources = files(
    frontendDir.dir("src"),
    frontendDir.file("index.html"),
    frontendDir.file("package.json"),
    frontendDir.file("package-lock.json"),
    frontendDir.file("tsconfig.json"),
    frontendDir.file("vite.config.ts"),
)

val buildFrontend by tasks.registering(Exec::class) {
    description = "frontend を型検査して Vite でビルドする。"
    dependsOn(npmCi)
    workingDir = frontendDir.asFile
    commandLine(npm, "run", "build")
    inputs.files(frontendSources)
    outputs.dir(frontendDir.dir("dist"))
}

val testFrontend by tasks.registering(Exec::class) {
    description = "frontend のテスト(Vitest)を実行する。"
    dependsOn(npmCi)
    workingDir = frontendDir.asFile
    commandLine(npm, "test")
    inputs.files(frontendSources)
    // 出力のないタスクは常に再実行されるため、成功の印を出力として残す。
    val done = layout.buildDirectory.file("frontend-test/done")
    outputs.file(done)
    doLast { done.get().asFile.apply { parentFile.mkdirs(); writeText("ok\n") } }
}

tasks.processResources {
    from(buildFrontend) { into("static") }
}

tasks.check {
    dependsOn(testFrontend)
}

tasks.clean {
    delete(frontendDir.dir("dist"))
}
