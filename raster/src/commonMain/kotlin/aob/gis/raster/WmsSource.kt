package aob.gis.raster

import aob.gis.map.RasterImage
import aob.gis.map.TileGrid
import aob.gis.map.TileSource
import aob.gis.projection.Epsg
import aob.gis.projection.Equirectangular
import kotlin.math.abs
import kotlin.math.round

/**
 * A Web Map Service (WMS), version 1.1.1 or 1.3.0. The map is requested in square pieces.
 *
 * In a browser, the server must allow other websites to read its pictures (CORS).
 *
 * @param url address of the service. Parameters that it already has are kept.
 * @param layers names of the layers, from bottom to top.
 * @param epsg coordinate system to ask for. The server must offer it, and [Epsg] must know it. Most
 *   servers offer 3857 (Web Mercator) and 4326 (longitude and latitude, which includes the poles).
 * @param grid how to divide the map, if the usual grid of the coordinate system does not fit.
 * @param styles one style for each layer, or none for the server's own choice.
 * @param transparent true to see the layers below where the map is empty.
 * @param parameters further parameters, such as `TIME`.
 */
public class WmsSource(
    private val url: String,
    private val layers: List<String>,
    private val epsg: Int = 3857,
    override val grid: TileGrid = TileGrid.world(supported(epsg), tileSize = 512),
    private val styles: List<String> = emptyList(),
    private val format: String = "image/png",
    private val transparent: Boolean = true,
    private val version: String = "1.3.0",
    private val parameters: Map<String, String> = emptyMap(),
    override val attribution: String = "",
    private val headers: Map<String, String> = emptyMap(),
) : TileSource {
    init {
        require(layers.isNotEmpty()) { "A WMS needs the name of at least one layer" }
        require(version == "1.1.1" || version == "1.3.0") { "WMS version $version is not supported" }
        require(grid.projection.name == supported(epsg).name) { "The grid must have the projection of EPSG:$epsg" }
    }

    override suspend fun load(zoom: Int, column: Int, row: Int): RasterImage? =
        fetchImage(address(zoom, column, row), headers)

    internal fun address(zoom: Int, column: Int, row: Int): String {
        val bounds = grid.bounds(zoom, column, row)
        val unit = if (epsg == 4326) 1.0 / Equirectangular.METRES_PER_DEGREE else 1.0
        val x0 = (bounds.minX * unit).plain()
        val y0 = (bounds.minY * unit).plain()
        val x1 = (bounds.maxX * unit).plain()
        val y1 = (bounds.maxY * unit).plain()
        // Version 1.3.0 follows the axis order of the register, which puts latitude first.
        val northFirst = version == "1.3.0" && epsg in NORTH_FIRST
        val all = linkedMapOf(
            "SERVICE" to "WMS",
            "VERSION" to version,
            "REQUEST" to "GetMap",
            "LAYERS" to layers.joinToString(","),
            "STYLES" to styles.joinToString(","),
            (if (version == "1.3.0") "CRS" else "SRS") to "EPSG:$epsg",
            "BBOX" to if (northFirst) "$y0,$x0,$y1,$x1" else "$x0,$y0,$x1,$y1",
            "WIDTH" to grid.tileSize.toString(),
            "HEIGHT" to grid.tileSize.toString(),
            "FORMAT" to format,
            "TRANSPARENT" to if (transparent) "TRUE" else "FALSE",
        )
        all += parameters
        val separator = if ('?' !in url) "?" else if (url.endsWith("?") || url.endsWith("&")) "" else "&"
        return url + separator + all.entries.joinToString("&") { "${encode(it.key)}=${encode(it.value)}" }
    }

    private companion object {
        /** Longitude and latitude, and Universal Polar Stereographic. */
        val NORTH_FIRST = setOf(4326, 32661, 32761)

        fun supported(epsg: Int) =
            requireNotNull(Epsg.projection(epsg)) { "EPSG:$epsg is not supported" }

        /** Nine decimals and never an exponent, which some servers cannot read. */
        fun Double.plain(): String {
            val billionths = round(abs(this) * 1e9).toLong()
            val fraction = (billionths % 1_000_000_000).toString().padStart(9, '0').trimEnd('0')
            val sign = if (this < 0 && billionths != 0L) "-" else ""
            return sign + billionths / 1_000_000_000 + if (fraction.isEmpty()) "" else ".$fraction"
        }

        fun encode(text: String): String = buildString {
            for (byte in text.encodeToByteArray()) {
                val char = byte.toInt().toChar()
                if (char in 'a'..'z' || char in 'A'..'Z' || char in '0'..'9' || char in "-._~,:/") {
                    append(char)
                } else {
                    append('%').append((byte.toInt() and 0xFF).toString(16).uppercase().padStart(2, '0'))
                }
            }
        }
    }
}
