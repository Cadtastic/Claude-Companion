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

dependencyResolutionManagement {
    repositoriesMode = RepositoriesMode.FAIL_ON_PROJECT_REPOS
    repositories {
        google {
            content {
                includeGroupByRegex("com\\.android.*")
                includeGroupByRegex("com\\.google.*")
                includeGroupByRegex("androidx.*")
            }
        }
        mavenCentral()
    }
}

rootProject.name = "claude-companion"

// Pure Kotlin/JVM modules (Clean Architecture core, ADR-0003 / ADR-0006).
include(":domain")
include(":data")

// Android modules.
include(":data-android")
include(":hardware")
include(":app")

// Feature modules: Compose UI + ViewModel, depending on :domain only (ARD §4).
include(":feature-look")
