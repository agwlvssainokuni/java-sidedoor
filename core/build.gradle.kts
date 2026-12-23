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

    // Web と AspectJ は対象アプリが持つ前提とし、必須にしない。
    compileOnly("org.springframework.boot:spring-boot-starter-web")
    compileOnly("org.springframework.boot:spring-boot-starter-aspectj")

    testImplementation("org.springframework.boot:spring-boot-starter-test")
    testImplementation("org.springframework.boot:spring-boot-starter-web")
    testImplementation("org.springframework.boot:spring-boot-starter-webmvc-test")
    testImplementation("org.springframework.boot:spring-boot-starter-aspectj")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
}

tasks.jar {
    manifest {
        attributes("Automatic-Module-Name" to "cherry.sidedoor.core")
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
