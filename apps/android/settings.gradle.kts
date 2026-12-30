pluginManagement {
    repositories {
        google()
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

rootProject.name = "akon-money"

include(
    ":app",
    ":core:ffi",
    ":domain",
    ":data",
    ":ui:core",
    ":ui:feature:home",
    ":ui:feature:editor",
    ":ui:feature:history",
    ":ui:feature:tags",
    ":ui:feature:more",
    ":ui:feature:settings",
    ":ui:feature:backup",
    ":ui:feature:insights",
    ":ui:feature:sync",
    ":ui:feature:scan",
    ":konsist",
)
