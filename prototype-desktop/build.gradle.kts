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
    // With -Pquick as well, the steps are short, only to see that everything works.
    if (providers.gradleProperty("quick").isPresent) args("--quick")
    // With -Pfile=map.mbtiles it opens a map file, and with -Pfile=folder the DTED files in there.
    providers.gradleProperty("file").orNull?.let { args(rootProject.file(it).path) }
    // GLFW only works on the first thread of a macOS process.
    if (main.contains("OpenGl") && OperatingSystem.current().isMacOsX) jvmArgs("-XstartOnFirstThread")
}

registerRun("runOpenGl", "Runs the prototype with direct OpenGL.", "aob.gis.prototype.OpenGlMainKt")
registerRun("runSkia", "Runs the prototype with Skia, the engine inside Compose.", "aob.gis.prototype.SkiaMainKt")

/**
 * Makes a program that starts with a double click and brings its own Java, for the system that this runs on.
 * It lands in build/apps. The Java that runs Gradle needs jpackage, which every full JDK has.
 */
fun registerApp(name: String, title: String, main: String, options: List<String> = emptyList()): TaskProvider<Exec> {
    val jars = tasks.register<Sync>("${name}Jars") {
        val compilation = kotlin.jvm().compilations["main"]
        from(tasks.named("jvmJar"), compilation.runtimeDependencyFiles)
        into(layout.buildDirectory.dir("jars/$name"))
        duplicatesStrategy = DuplicatesStrategy.FAIL
    }
    return tasks.register<Exec>(name) {
        dependsOn(jars)
        val input = layout.buildDirectory.dir("jars/$name").get().asFile
        val apps = layout.buildDirectory.dir("apps").get().asFile
        val app = apps.resolve(if (system == "macos") "$title.app" else title)
        val jar = tasks.named<Jar>("jvmJar").flatMap { it.archiveFileName }.get()
        inputs.dir(input)
        outputs.dir(app)
        doFirst { app.deleteRecursively() }
        val jpackage = File(System.getProperty("java.home"), "bin/jpackage${if (system == "windows") ".exe" else ""}")
        commandLine(
            listOf(
                jpackage.path, "--type", "app-image", "--name", title, "--app-version", "1.0.0",
                "--input", input.path, "--dest", apps.path, "--main-jar", jar, "--main-class", main,
                "--add-modules", "java.desktop,java.logging,java.net.http,java.prefs,java.sql,jdk.crypto.ec,jdk.unsupported",
                "--jlink-options", "--strip-debug --no-header-files --no-man-pages --compress zip-6",
            ) + options.flatMap { listOf("--java-options", it) },
        )
    }
}

val firstThread = if (OperatingSystem.current().isMacOsX) listOf("-XstartOnFirstThread") else emptyList()
val openGlApp = registerApp("openGlApp", "AoB GIS OpenGL", "aob.gis.prototype.OpenGlMainKt", firstThread)
val skiaApp = registerApp("skiaApp", "AoB GIS Skia", "aob.gis.prototype.SkiaMainKt")

tasks.register("apps") {
    group = "prototype"
    description = "Makes both desktop versions as programs that need no Java, in build/apps."
    dependsOn(openGlApp, skiaApp)
}
