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

include(":core", ":epsg", ":index", ":formats", ":map", ":drawing", ":raster", ":symbols", ":table", ":wfs", ":prototype", ":prototype-desktop", ":benchmarks")
