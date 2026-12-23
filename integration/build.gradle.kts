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

// 実際の構成(Spring Security、Spring Data JPA、DevTools)のアプリへの組込みを確かめる、テスト専用のモジュール。

// あるときとないときの両方を試すため、テストのクラスパスには入れず、場所だけをテストへ渡す。
val hibernateModule = configurations.create("hibernateModule")

dependencies {
    testImplementation(platform(libs.spring.boot.bom))
    testImplementation(project(":core"))
    testImplementation("org.springframework.boot:spring-boot-starter-web")
    testImplementation("org.springframework.boot:spring-boot-starter-security")
    testImplementation("org.springframework.boot:spring-boot-starter-data-jpa")
    testImplementation("org.springframework.boot:spring-boot-starter-aspectj")
    testRuntimeOnly("org.springframework.boot:spring-boot-devtools")
    testRuntimeOnly("com.h2database:h2")
    testImplementation("org.springframework.boot:spring-boot-starter-test")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")

    hibernateModule(platform(libs.spring.boot.bom))
    hibernateModule("tools.jackson.datatype:jackson-datatype-hibernate7") {
        isTransitive = false
    }
}

// 成果物は作らない。
tasks.jar {
    enabled = false
}

tasks.test {
    val modulePath = files(hibernateModule)
    inputs.files(modulePath).withNormalizer(ClasspathNormalizer::class)
    jvmArgumentProviders.add(CommandLineArgumentProvider {
        listOf("-Dintegration.hibernate-module=${modulePath.asPath}")
    })
}
