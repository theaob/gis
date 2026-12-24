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
            // Puts OpenGL into a Swing window.
            implementation(libs.lwjgl.awt)
            // Its own dependencies, in the same version as the rest.
            runtimeOnly(libs.lwjgl.jawt)
            runtimeOnly(libs.lwjgl.egl)
        }
    }
}

val mainName = "aob.gis.prototype.MainKt"

// GLFW only works on the first thread of a macOS process.
val firstThread = if (OperatingSystem.current().isMacOsX) listOf("-XstartOnFirstThread") else emptyList()

tasks.register<JavaExec>("runDesktop") {
    group = "prototype"
    description = "Runs the prototype on the desktop."
    val compilation = kotlin.jvm().compilations["main"]
    classpath(compilation.output.allOutputs, compilation.runtimeDependencyFiles)
    mainClass = mainName
    // With -Pbenchmark the program prints a report and closes.
    if (providers.gradleProperty("benchmark").isPresent) args("--benchmark")
    // With -Pquick as well, the steps are short, only to see that everything works.
    if (providers.gradleProperty("quick").isPresent) args("--quick")
    // The window without the toolbar and the item list, as on a Mac.
    if (providers.gradleProperty("mapOnly").isPresent) args("--map-only")
    // With -Pfile=map.mbtiles it opens a map file, and with -Pfile=folder the DTED files in there.
    providers.gradleProperty("file").orNull?.let { args(rootProject.file(it).path) }
    jvmArgs(firstThread)
}

val appJars = tasks.register<Sync>("appJars") {
    val compilation = kotlin.jvm().compilations["main"]
    from(tasks.named("jvmJar"), compilation.runtimeDependencyFiles)
    into(layout.buildDirectory.dir("jars"))
    duplicatesStrategy = DuplicatesStrategy.FAIL
}

/**
 * Makes a program that starts with a double click and brings its own Java, for the system that this runs on.
 * It lands in build/apps. The Java that runs Gradle needs jpackage, which every full JDK has.
 */
tasks.register<Exec>("app") {
    group = "prototype"
    description = "Makes the desktop version as a program that needs no Java, in build/apps."
    dependsOn(appJars)
    val title = "AoB GIS"
    val input = layout.buildDirectory.dir("jars").get().asFile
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
            "--input", input.path, "--dest", apps.path, "--main-jar", jar, "--main-class", mainName,
            "--add-modules", "java.desktop,java.logging,java.net.http,java.prefs,java.sql,jdk.crypto.ec,jdk.unsupported",
            "--jlink-options", "--strip-debug --no-header-files --no-man-pages --compress zip-6",
        ) + firstThread.flatMap { listOf("--java-options", it) },
    )
}
