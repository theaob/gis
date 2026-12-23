import org.gradle.internal.os.OperatingSystem

plugins {
    alias(libs.plugins.kotlin.multiplatform)
}

val system: String = OperatingSystem.current().let {
    if (it.isMacOsX) "macos" else if (it.isWindows) "windows" else "linux"
}
val isArm: Boolean = System.getProperty("os.arch") in setOf("aarch64", "arm64")

kotlin {
    jvm()

    sourceSets {
        jvmMain.dependencies {
            implementation(project(":prototype"))
            for (library in listOf(libs.lwjgl.core, libs.lwjgl.glfw, libs.lwjgl.opengl)) {
                implementation(library)
                val natives = "natives-$system${if (isArm) "-arm64" else ""}"
                runtimeOnly("${library.get().module}:${libs.versions.lwjgl.get()}:$natives")
            }
            // The version that Compose Multiplatform 1.13.0 uses.
            implementation(libs.skiko.awt)
            val runtime = "skiko-awt-runtime-$system-${if (isArm) "arm64" else "x64"}"
            runtimeOnly("org.jetbrains.skiko:$runtime:${libs.versions.skiko.get()}")
        }
    }
}

fun registerRun(name: String, about: String, main: String) = tasks.register<JavaExec>(name) {
    group = "prototype"
    description = about
    val compilation = kotlin.jvm().compilations["main"]
    classpath(compilation.output.allOutputs, compilation.runtimeDependencyFiles)
    mainClass = main
    // With -Pbenchmark the program prints a report and closes.
    if (providers.gradleProperty("benchmark").isPresent) args("--benchmark")
    // With -Pfile=map.mbtiles it opens a map file, and with -Pfile=folder the DTED files in there.
    providers.gradleProperty("file").orNull?.let { args(rootProject.file(it).path) }
    // GLFW only works on the first thread of a macOS process.
    if (main.contains("OpenGl") && OperatingSystem.current().isMacOsX) jvmArgs("-XstartOnFirstThread")
}

registerRun("runOpenGl", "Runs the prototype with direct OpenGL.", "aob.gis.prototype.OpenGlMainKt")
registerRun("runSkia", "Runs the prototype with Skia, the engine inside Compose.", "aob.gis.prototype.SkiaMainKt")
