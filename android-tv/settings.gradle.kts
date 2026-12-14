pluginManagement {
    repositories {
        gradlePluginPortal()
        google()
        mavenCentral()
    }
}
dependencyResolutionManagement {
    repositories {
        google()
        mavenCentral()
    }
}
rootProject.name = "HonggTV"
include(":core")
if (!providers.gradleProperty("coreOnly").isPresent) include(":app")
