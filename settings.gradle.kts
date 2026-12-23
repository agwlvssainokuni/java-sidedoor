rootProject.name = "java-sidedoor"

dependencyResolutionManagement {
    repositories {
        mavenCentral()
    }
}

include("core", "demo", "cli", "webconsole")
