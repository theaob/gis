package aob.gis.prototype

import aob.gis.raster.FileSource
import java.io.File

internal const val WINDOW_WIDTH = 1280
internal const val WINDOW_HEIGHT = 800
internal const val HELP = "keys 1 to 4 change the projection, 0 shows the whole map, B the next background"

internal fun loadLand(): ByteArray =
    checkNotNull(Demo::class.java.getResourceAsStream("/land.geojson")) { "land.geojson is missing" }
        .use { it.readBytes() }

/** Opens the map file that was named on the command line, if there is one. */
internal fun Demo.openFile(args: Array<String>) {
    val file = args.firstOrNull { !it.startsWith("--") }?.let(::File) ?: return
    background.open(file.name, FileSource(file))
}

internal fun Demo.nextBackground(pixelRatio: Float) =
    background.choose((Background.NAMES.indexOf(background.name) + 1) % Background.NAMES.size, pixelRatio)

/** Projection, background with its credit, and what went wrong, for the title of the window. */
internal fun Demo.describe(): String =
    listOf(scene.view.projection.name, background.name, background.attribution, background.problem)
        .filter { it.isNotEmpty() && it != "None" }.joinToString(", ")

/** Milliseconds since the program started. */
internal class Clock {
    private val start = System.nanoTime()
    fun millis(): Double = (System.nanoTime() - start) / 1e6
}
