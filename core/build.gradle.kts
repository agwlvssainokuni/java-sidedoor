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
    `java-library`
    `maven-publish`
}

dependencies {
    api(platform(libs.spring.boot.bom))
    api("org.jspecify:jspecify")
    implementation("org.springframework.boot:spring-boot-starter")
    implementation("org.springframework.boot:spring-boot-starter-json")
    implementation(libs.graal.polyglot)
    runtimeOnly(libs.graal.js)

    // Web、AspectJ、トランザクションの部品は対象アプリが持つ前提とし、必須にしない。
    compileOnly("org.springframework.boot:spring-boot-starter-web")
    compileOnly("org.springframework.boot:spring-boot-starter-aspectj")
    compileOnly("org.springframework:spring-tx")

    testImplementation("org.springframework.boot:spring-boot-starter-test")
    testImplementation("org.springframework.boot:spring-boot-starter-web")
    testImplementation("org.springframework.boot:spring-boot-starter-webmvc-test")
    testImplementation("org.springframework.boot:spring-boot-starter-aspectj")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
}

tasks.jar {
    manifest {
        attributes(
            "Automatic-Module-Name" to "cherry.sidedoor.core",
            // API が答える版を、アプリの jar にまとめ直されたときの、アプリの版と取り違えないため。
            "Implementation-Title" to "java-sidedoor-core",
        )
    }
}

// 手元や社内の Maven リポジトリへ入れるため(公開リポジトリへは出さない)。配るのは、下の zip。
publishing {
    publications {
        create<MavenPublication>("core") {
            from(components["java"])
            artifactId = "java-sidedoor-core"
        }
    }
}

// 配布用の zip。展開した所が、そのまま Maven リポジトリになる。
// 版の一覧(maven-metadata)は入れない。~/.m2/repository に展開したとき、そこにある一覧を上書きしてしまうため。
val corePublication = publishing.publications.getByName<MavenPublication>("core")
val mavenZip = tasks.register<Zip>("mavenZip") {
    description = "core を、Maven リポジトリの形の zip にする。"
    archiveFileName = "java-sidedoor-core-maven.zip"
    destinationDirectory = layout.buildDirectory.dir("libs")

    val base = "${corePublication.groupId.replace('.', '/')}/${corePublication.artifactId}/${corePublication.version}"
    val name = "${corePublication.artifactId}-${corePublication.version}"
    into(base) {
        from(tasks.jar) { rename { "$name.jar" } }
        from(tasks.named<GenerateMavenPom>("generatePomFileForCorePublication").map { it.destination }) {
            rename { "$name.pom" }
        }
        from(tasks.named<GenerateModuleMetadata>("generateMetadataFileForCorePublication").map { it.outputFile }) {
            rename { "$name.module" }
        }
    }
}

tasks.assemble {
    dependsOn(mavenZip)
}
