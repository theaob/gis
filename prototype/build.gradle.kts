import org.jetbrains.kotlin.gradle.ExperimentalWasmDsl
import org.jetbrains.kotlin.gradle.dsl.KotlinBrowserBundler

plugins {
    alias(libs.plugins.kotlin.multiplatform)
}

kotlin {
    jvm()

    @OptIn(ExperimentalWasmDsl::class)
    wasmJs {
        outputModuleName = "aob-gis-prototype"
        // The output is plain ES modules, so the page needs no bundler.
        browser(bundler = KotlinBrowserBundler.NONE)
        nodejs()
        binaries.executable()
    }

    sourceSets {
        commonMain.dependencies {
            api(project(":map"))
            api(project(":drawing"))
            api(project(":raster"))
            api(project(":symbols"))
            api(project(":table"))
            api(project(":wfs"))
            implementation(project(":formats"))
        }
        commonTest.dependencies {
            implementation(kotlin("test"))
        }
    }
}
