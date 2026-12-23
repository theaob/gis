pluginManagement {
    repositories {
        mavenCentral()
        gradlePluginPortal()
    }
}

dependencyResolutionManagement {
    repositories {
        mavenCentral()
    }
}

rootProject.name = "aob-gis"

include(":core", ":index", ":formats", ":map", ":drawing", ":raster", ":symbols", ":prototype", ":prototype-desktop", ":benchmarks")
