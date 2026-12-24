package aob.gis.raster

import aob.gis.map.RasterImage
import aob.gis.map.TileGrid
import aob.gis.map.TileSource

/**
 * Tiles that a desktop application brings along in its own JAR, so that it has a map without a network.
 * In a browser, use [XyzSource] with the address of the tiles next to the page.
 *
 * @param path name of a tile's resource with the placeholders `{z}`, `{x}` and `{y}`, for example
 *   `/world/{z}/{y}/{x}.jpeg`.
 * @param owner a class of the JAR or module that holds the tiles.
 */
public class ResourceSource(
    private val path: String,
    private val owner: Class<*>,
    override val grid: TileGrid = TileGrid.webMercator(),
    override val attribution: String = "",
) : TileSource {
    override suspend fun load(zoom: Int, column: Int, row: Int): RasterImage? {
        val name = path.replace("{z}", "$zoom").replace("{x}", "$column").replace("{y}", "$row")
        enterFileThread()
        return owner.getResourceAsStream(name)?.use { decodeImage(it.readBytes()) }
    }
}
