package aob.gis.raster

import aob.gis.map.RasterImage
import aob.gis.map.TileGrid
import aob.gis.map.TileSource

/**
 * An online tile server, such as OpenStreetMap, a WMTS with a simple address, or your own.
 *
 * In a browser, the server must allow other websites to read its pictures (CORS).
 *
 * @param url address of a tile with the placeholders `{z}`, `{x}` and `{y}`. `{-y}` counts rows
 *   from the bottom, and `{s}` stands for one of [servers].
 * @param attribution the credit that the server's owner asks for. Show it on the map.
 * @param headers sent with each request on the desktop. Public servers often insist on a
 *   `User-Agent` that names your application. Browsers send their own.
 */
public class XyzSource(
    private val url: String,
    override val grid: TileGrid = TileGrid.webMercator(),
    override val attribution: String = "",
    private val headers: Map<String, String> = emptyMap(),
    private val servers: List<String> = emptyList(),
) : TileSource {
    init {
        require("{s}" !in url || servers.isNotEmpty()) { "The address has {s}, so it needs a list of servers" }
    }

    override suspend fun load(zoom: Int, column: Int, row: Int): RasterImage? =
        fetchImage(address(zoom, column, row), headers)

    internal fun address(zoom: Int, column: Int, row: Int): String {
        var address = url
            .replace("{z}", zoom.toString())
            .replace("{x}", column.toString())
            .replace("{y}", row.toString())
            .replace("{-y}", ((1 shl zoom) - 1 - row).toString())
        // The same tile always comes from the same server, so that caches work.
        if (servers.isNotEmpty()) address = address.replace("{s}", servers[(column + row) % servers.size])
        return address
    }
}
