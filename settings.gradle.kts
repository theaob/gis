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

include(":core", ":index", ":formats", ":map", ":raster", ":symbols", ":table", ":prototype", ":prototype-desktop", ":benchmarks")
