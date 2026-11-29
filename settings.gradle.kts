pluginManagement {
    repositories {
        google()
        mavenCentral()
        // Maven Central sometimes rate-limits / times out GitHub Actions; GCS mirror as fallback
        maven("https://maven-central.storage-download.googleapis.com/maven2/")
        gradlePluginPortal()
    }
}
dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
        // Maven Central sometimes rate-limits / times out GitHub Actions; GCS mirror as fallback
        maven("https://maven-central.storage-download.googleapis.com/maven2/")
    }
}
rootProject.name = "HMXAI"
include(":core", ":app")
