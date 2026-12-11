pluginManagement {
    repositories {
        google {
            content {
                includeGroupByRegex("com\\.android.*")
                includeGroupByRegex("com\\.google.*")
                includeGroupByRegex("androidx.*")
            }
        }
        mavenCentral()
        gradlePluginPortal()
    }
}
plugins {
    id("org.gradle.toolchains.foojay-resolver-convention") version "1.0.0"
}
dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
    }
}

rootProject.name = "geekplay"
include(":app")
include(":product-settings")
include(":host-ui-model")
include(":projection-presentation-android")
include(":media-runtime")
include(":platform-android")
include(":platform-byd")
include(":platform-gkui")
include(":platform-host")
include(":projection-application")
include(":projection-model")
include(":projection-maintenance")
include(":projection-runtime")
include(":protocol-carlife")
include(":protocol-carlife-ui")
include(":protocol-carplay")
include(":protocol-carplay-ui")
include(":transport-runtime")
include(":ui-geekplay")
include(":ui-host")
include(":vehicle-domain")
include(":vehicle-profiles")
