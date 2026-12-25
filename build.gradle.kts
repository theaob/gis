plugins {
    alias(libs.plugins.kotlin.multiplatform) apply false
}

allprojects {
    group = "io.github.theaob.gis"
    version = "0.1.0-SNAPSHOT"
}

/** The size limits of the product plan. The build fails when the library grows past one of them. */
val checkSizes by tasks.registering {
    group = "verification"
    description = "Checks the size of the library on the desktop and of the whole demo in the browser."
    // The map has no limit of its own on the desktop. The symbol library and the map data don't count.
    val modules = listOf("core", "charts", "epsg", "index", "formats", "drawing", "raster", "symbols", "table", "wfs")
    val jars = modules.map { project(":$it").layout.buildDirectory.dir("libs") }
    val web = project(":prototype").layout.buildDirectory.dir("dist/wasmJs/productionExecutable")
    dependsOn(modules.map { ":$it:jvmJar" }, ":prototype:wasmJsBrowserDistribution")
    val version = version.toString()
    doLast {
        fun check(name: String, bytes: Long, limit: Long) {
            println("$name: ${bytes / 1000} KB of at most ${limit / 1000} KB")
            if (bytes > limit) throw GradleException("$name is ${bytes / 1000} KB, more than the limit of ${limit / 1000} KB")
        }
        val desktop = modules.zip(jars).sumOf { (module, folder) ->
            folder.get().file("$module-jvm-$version.jar").asFile.also { require(it.isFile) { "$it is missing" } }.length()
        }
        check("Desktop, every module except the map", desktop, 1_000_000)
        val files = web.get().asFile.listFiles().orEmpty().filter { it.extension in setOf("wasm", "mjs", "html", "css", "svg") }
        require(files.any { it.extension == "wasm" }) { "The web build is missing" }
        val compressed = files.sumOf { file ->
            val bytes = java.io.ByteArrayOutputStream()
            java.util.zip.GZIPOutputStream(bytes).use { it.write(file.readBytes()) }
            bytes.size().toLong()
        }
        check("Web, the whole demo compressed", compressed, 500_000)
    }
}
