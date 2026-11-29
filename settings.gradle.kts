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
        // Xposed API (compileOnly; provided at runtime by LSPosed)
        maven { url = uri("https://api.xposed.info/") }
    }
}
rootProject.name = "WearBridge"
include(":app")
