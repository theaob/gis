import org.jetbrains.kotlin.gradle.ExperimentalWasmDsl
import org.jetbrains.kotlin.gradle.dsl.KotlinBrowserBundler
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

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

// The EPSG register, which the page loads when someone needs it, and the logo for its browser tab and its toolbar.
tasks.named<ProcessResources>("wasmJsProcessResources") {
    from(project(":epsg").file("src/commonMain/resources/epsg.txt"))
    from(rootProject.file("logo")) { include("icon-small.svg", "icon-touch.png", "mark-on-dark.svg") }
}

/** The day and the name of the commit that this is built from, or nothing outside of a Git repository. */
val commit: Provider<String> = providers.exec {
    commandLine("git", "log", "-1", "--format=%cs %H")
    isIgnoreExitValue = true
}.standardOutput.asText.map { it.trim() }

/** What the about window says about the version. */
val versionFile = tasks.register("versionFile") {
    val commit = commit
    val folder = layout.buildDirectory.dir("version")
    inputs.property("commit", commit)
    outputs.dir(folder)
    doLast {
        val text = commit.get().split(' ').takeIf { it.size == 2 }?.let { (day, name) ->
            "Version of ${LocalDate.parse(day).format(DateTimeFormatter.ofPattern("d MMMM yyyy", Locale.ENGLISH))} (${name.take(7)})"
        }
        folder.get().file("version.txt").asFile.writeText(text ?: "Unknown version")
    }
}
for (name in listOf("jvmProcessResources", "wasmJsProcessResources")) {
    tasks.named<ProcessResources>(name) { from(versionFile) }
}
