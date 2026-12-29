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

rootProject.name = "VisteonConnect"

include(
    ":app",
    ":core",
    ":domain",
    ":data",
    ":navigation",
    ":bluetooth",
    ":home",
    ":settings",
    ":diagnostics",
)
