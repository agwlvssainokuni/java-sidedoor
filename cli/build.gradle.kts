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

// 応答の見本。core のテストで本物と同じことを確かめたものを、ここでは偽のサーバの応答に使う。
tasks.processTestResources {
    from(rootProject.layout.projectDirectory.dir("core/src/test/resources/api")) { into("api") }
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
