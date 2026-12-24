package aob.gis.prototype

import aob.gis.raster.fetchBytes

/** The files lie next to the page, which loads only those for the places that it shows. */
internal actual suspend fun loadWorldTerrain(path: String): ByteArray = fetchBytes("$WORLD_TERRAIN/$path")
