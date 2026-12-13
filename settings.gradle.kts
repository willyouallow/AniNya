pluginManagement {
    includeBuild("build-logic")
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
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
        maven(url = "https://jitpack.io")
    }
}

enableFeaturePreview("TYPESAFE_PROJECT_ACCESSORS")

rootProject.name = "AniNya"

include(":app")

include(":core:common")
include(":core:model")
include(":core:datastore")
include(":core:database")
include(":core:network")
include(":core:designsystem")
include(":core:player")

include(":provider:api")
include(":provider:aniliberty")
include(":provider:aniyomi-bridge")

include(":data:catalog")
include(":data:skip")
include(":data:tracker")
include(":data:download")

include(":feature:home")
include(":feature:catalog")
include(":feature:details")
include(":feature:player")
include(":feature:extensions")
include(":feature:library")
include(":feature:downloads")
