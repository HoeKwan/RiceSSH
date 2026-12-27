// Gradle settings for RiceSSH.
// Resolves plugins from Google Maven, Maven Central, and the Gradle Plugin Portal, then includes
// the single Android application module.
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

rootProject.name = "RiceSSH"
include(":app")
