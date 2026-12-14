pluginManagement {
    repositories {
        google()
        // Google-hosted full mirror of Maven Central — used instead of
        // repo.maven.apache.org / plugins.gradle.org because this sandbox's
        // egress path is unreliable for several hosts; *.google.com and
        // *.googleapis.com are the most reliable routes out.
        maven { url = uri("https://maven-central.storage-download.googleapis.com/maven2") }
        gradlePluginPortal()
    }
}
dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        maven { url = uri("https://maven-central.storage-download.googleapis.com/maven2") }
    }
}
rootProject.name = "MtgPackOdds"
include(":app")
