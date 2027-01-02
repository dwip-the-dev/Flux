pluginManagement {
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}

// JDK toolchain auto-provisioning (app module pins jvmToolchain(21) because
// MoonGetter ships Java 21 bytecode; without a local JDK 21 this downloads
// one instead of failing unit tests with UnsupportedClassVersionError).
plugins {
    id("org.gradle.toolchains.foojay-resolver-convention") version "1.0.0"
}

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
        maven { url = uri("https://jitpack.io") }
    }
}

rootProject.name = "Flux"
include(":app")
