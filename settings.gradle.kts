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

// Feature modules (ARD §4): Compose screen + ViewModel, depend on :domain only.
include(":feature-duet")
include(":feature-look")
include(":feature-dock")
include(":feature-capture")
include(":feature-devpager")
include(":feature-reminders")
include(":feature-guard")
include(":feature-camerareport")
include(":feature-roomcheck")
include(":feature-trackers")
include(":feature-panic")
