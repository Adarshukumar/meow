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
        // FrostWire's own Maven repo (jlibtorrent is not on Maven Central)
        maven { url = uri("https://dl.frostwire.com/maven") }
    }
}
rootProject.name = "RAGO"
include(":app")
