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
            for (library in listOf(libs.lwjgl.core, libs.lwjgl.opengl)) {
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

// The logo in the toolbar.
tasks.named<ProcessResources>("jvmProcessResources") {
    from(rootProject.file("logo")) { include("mark-on-dark.svg") }
}

val mainName = "aob.gis.prototype.MainKt"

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
    // With -Pfile=map.mbtiles it opens a map file, and with -Pfile=folder the DTED files in there.
    providers.gradleProperty("file").orNull?.let { args(rootProject.file(it).path) }
}

/**
 * The web version, which the long test shows in a browser. It has the same files as in site/build.sh, except for the
 * terrain of the world, which the desktop version brings along anyway.
 */
val webJar = tasks.register<Jar>("webJar") {
    dependsOn(":prototype:wasmJsBrowserDistribution")
    archiveBaseName = "web"
    from(project(":prototype").layout.buildDirectory.dir("dist/wasmJs/productionExecutable")) {
        val symbols = "vendors/@armyc2.c5isr.renderer/mil-sym-ts-web"
        include("*.html", "*.mjs", "*.css", "*.wasm", "icons.svg", "icon-small.svg", "icon-touch.png", "mark-on-dark.svg", "version.txt", "land.geojson", "epsg.txt", "terrain/**", "bluemarble/**", "charts/**")
        include("$symbols/C5Ren.mjs", "$symbols/LICENSE")
    }
    into("web")
}

tasks.register<JavaExec>("longTest") {
    group = "prototype"
    description = "Runs the map for 8 hours on the desktop and in a browser, and reports if its memory grows."
    val compilation = kotlin.jvm().compilations["main"]
    classpath(compilation.output.allOutputs, compilation.runtimeDependencyFiles, webJar)
    mainClass = mainName
    args("--long-test")
    jvmArgs("-XX:NativeMemoryTracking=summary")
    // More options, such as -Poptions="--minutes=30 --only=browser".
    providers.gradleProperty("options").orNull?.let { args(it.split(' ')) }
}

val appJars = tasks.register<Sync>("appJars") {
    val compilation = kotlin.jvm().compilations["main"]
    from(tasks.named("jvmJar"), webJar, compilation.runtimeDependencyFiles)
    // The license asks that every copy comes with it.
    from(rootProject.file("LICENSE.md"))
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
    val title = "The AoB's GIS"
    val input = layout.buildDirectory.dir("jars").get().asFile
    val apps = layout.buildDirectory.dir("apps").get().asFile
    val app = apps.resolve(if (system == "macos") "$title.app" else title)
    val jar = tasks.named<Jar>("jvmJar").flatMap { it.archiveFileName }.get()
    val icon = file("icons/" + mapOf("macos" to "macos.icns", "windows" to "windows.ico", "linux" to "linux.png")[system])
    inputs.dir(input)
    inputs.file(icon)
    outputs.dir(app)
    // More programs next to the first one.
    val tests = mapOf("8-hour test" to "--long-test", "memory comparison" to "--compare-memory")
    val properties = tests.mapValues { layout.buildDirectory.file("${it.key}.properties").get().asFile }
    doFirst {
        app.deleteRecursively()
        for ((name, file) in properties) {
            file.writeText("arguments=${tests[name]}\njava-options=-XX:NativeMemoryTracking=summary\nicon=${icon.invariantSeparatorsPath}\n")
        }
    }
    val jpackage = File(System.getProperty("java.home"), "bin/jpackage${if (system == "windows") ".exe" else ""}")
    commandLine(
        listOf(
            jpackage.path, "--type", "app-image", "--name", title, "--app-version", "1.0.0", "--icon", icon.path,
            "--input", input.path, "--dest", apps.path, "--main-jar", jar, "--main-class", mainName,
            "--add-modules", "java.desktop,java.logging,java.management,java.net.http,java.prefs,java.sql,jdk.crypto.ec,jdk.httpserver,jdk.management,jdk.unsupported",
            "--jlink-options", "--strip-debug --no-header-files --no-man-pages --compress zip-6",
        ) + properties.flatMap { (name, file) -> listOf("--add-launcher", "$title $name=${file.path}") },
    )
}
