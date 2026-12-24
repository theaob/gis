package aob.gis.prototype

import aob.gis.raster.RasterException

internal actual suspend fun loadWorldTerrain(path: String): ByteArray =
    Demo::class.java.getResourceAsStream("/$WORLD_TERRAIN/$path")?.use { it.readBytes() }
        ?: throw RasterException("The terrain that comes with the program is missing")
