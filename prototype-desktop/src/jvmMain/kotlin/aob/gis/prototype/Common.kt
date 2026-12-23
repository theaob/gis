package aob.gis.prototype

internal const val WINDOW_WIDTH = 1280
internal const val WINDOW_HEIGHT = 800
internal const val HELP = "keys 1 to 4 change the projection, 0 shows the whole map, G groups nearby items"

internal fun loadLand(): ByteArray =
    checkNotNull(Demo::class.java.getResourceAsStream("/land.geojson")) { "land.geojson is missing" }
        .use { it.readBytes() }

/** Milliseconds since the program started. */
internal class Clock {
    private val start = System.nanoTime()
    fun millis(): Double = (System.nanoTime() - start) / 1e6
}
