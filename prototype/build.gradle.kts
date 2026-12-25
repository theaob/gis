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
            api(project(":charts"))
            api(project(":epsg"))
            implementation(project(":formats"))
        }
        commonTest.dependencies {
            implementation(kotlin("test"))
        }
    }
}

// Nothing outside of the program uses its types, so they need no order that other programs could rely on. That saves 3 KB.
tasks.withType<org.jetbrains.kotlin.gradle.targets.wasm.binaryen.BinaryenExec>().configureEach {
    binaryenArguments.add("--minimize-rec-groups")
}

// The EPSG register, which the page loads when someone needs it, and the logo for its browser tab.
tasks.named<ProcessResources>("wasmJsProcessResources") {
    from(project(":epsg").file("src/commonMain/resources/epsg.txt"))
    from(rootProject.file("logo")) { include("icon-small.svg", "icon-touch.png") }
}
