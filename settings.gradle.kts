pluginManagement {
    repositories {
        google {
            content {
                includeGroupByRegex("com\\.android.*")
                includeGroupByRegex("com\\.google.*")
                includeGroupByRegex("androidx.*")
            }
        }
        gradlePluginPortal()
        mavenCentral()
    }
}

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google {
            content {
                includeGroupByRegex("com\\.android.*")
                includeGroupByRegex("com\\.google\\.android.*")
                // Unified Test Platform, used by AGP to run instrumented tests on emulators and phones.
                includeGroupByRegex("com\\.google\\.testing\\.platform.*")
                // ML Kit code scanner (QR pairing) and the Firebase components it depends on.
                includeGroupByRegex("com\\.google\\.mlkit.*")
                includeGroupByRegex("com\\.google\\.firebase.*")
                includeGroupByRegex("androidx.*")
            }
        }
        mavenCentral()
    }
}

rootProject.name = "afterlight-rescue"

include(":core:protocol")
include(":core:mesh")
include(":core:crypto")
include(":core:lifesignal")
include(":backend")
include(":app")
