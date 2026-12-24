package aob.gis.prototype

/** The folder with the world's land at DTED level 0, among the resources. `tools/dted_world.py` made it. */
const val WORLD_TERRAIN = "dted0"

/** Loads a file of the terrain that comes with the demo, for a `DtedPack`. */
internal expect suspend fun loadWorldTerrain(path: String): ByteArray
