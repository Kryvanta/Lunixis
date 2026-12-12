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
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
    }
}

rootProject.name = "Lunixis"

include(
    ":core:runtime",
    ":core:session",
    ":core:terminal",
    ":core:display",
    ":core:input",
    ":core:gpu",
    ":app"
)

include(":suite")
project(":suite").projectDir = file("suite/library")
