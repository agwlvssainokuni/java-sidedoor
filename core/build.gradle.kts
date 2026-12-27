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

tasks.test {
    // Mockito のエージェントの読込みに伴う、クラスデータ共有の警告を抑止する。
    jvmArgs("-Xshare:off")
}

// 手元や社内の Maven リポジトリへ入れるため(公開リポジトリへは出さない)。
publishing {
    publications {
        create<MavenPublication>("core") {
            from(components["java"])
            artifactId = "java-sidedoor-core"
        }
    }
}
