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

plugins {
    alias(libs.plugins.spring.boot)
}

dependencies {
    implementation(platform(libs.spring.boot.bom))
    implementation("org.jspecify:jspecify")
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
val npmName = if (System.getProperty("os.name").lowercase().contains("windows")) "npm.cmd" else "npm"

// コマンド名だけを渡すと、再利用された Gradle デーモンが起動したときの PATH(IDE から起動した場合など)で
// 探されて見つからないことがある。ビルドを実行した環境の PATH から絶対パスを求める。
val npm = providers.environmentVariable("PATH").map { path ->
    path.split(File.pathSeparator).filter { it.isNotEmpty() }.map { File(it, npmName) }
        .firstOrNull { it.canExecute() }?.absolutePath ?: npmName
}.getOrElse(npmName)

val npmCi = tasks.register<Exec>("npmCi") {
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
    // 応答の見本。型検査で types.ts と比べる(testing/apiSamples.ts)。
    rootProject.layout.projectDirectory.dir("core/src/test/resources/api"),
)

val buildFrontend = tasks.register<Exec>("buildFrontend") {
    description = "frontend を型検査して Vite でビルドする。"
    dependsOn(npmCi)
    workingDir = frontendDir.asFile
    commandLine(npm, "run", "build")
    inputs.files(frontendSources)
    outputs.dir(frontendDir.dir("dist"))
}

val testFrontend = tasks.register<Exec>("testFrontend") {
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
