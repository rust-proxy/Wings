pluginManagement {
    repositories {
        google {
            content {
                includeGroupByRegex("com\\.android.*")
                includeGroupByRegex("com\\.google.*")
                includeGroupByRegex("androidx.*")
            }
        }
        maven("https://maven.bitsycore.com/releases") {
            content {
                includeGroupByRegex("com\\.bitsycore.*")
            }
        }
        mavenCentral()
        gradlePluginPortal()
    }
}
plugins {
    id("org.gradle.toolchains.foojay-resolver-convention") version "1.0.0"
}

rootProject.name = "Wings"
include(":android-app")
include(":android-bindings")
include(":shared")
include(":controller")
include(":desktop-app")
include(":traffic-test")
