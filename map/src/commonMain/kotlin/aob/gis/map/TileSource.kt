package aob.gis.map

import aob.gis.geometry.Bounds
import aob.gis.projection.Equirectangular
import aob.gis.projection.Projection
import aob.gis.projection.WebMercator

/**
 * Delivers the pictures of a [RasterLayer]: a tile server, a WMS, a file, or anything else that
 * can draw a square piece of the world.
 */
public interface TileSource {
    public val grid: TileGrid

    /** Credit that the owner of the map wants to see on screen, or an empty text. */
    public val attribution: String get() = ""

    /**
     * Loads one tile. It is called on the thread that draws, must not block it, and may resume on
     * any thread. Several tiles are requested at once.
     *
     * @return the picture, or null if the source has nothing there. After an exception the layer
     *   tries again later.
     */
    public suspend fun load(zoom: Int, column: Int, row: Int): RasterImage?
}

/**
 * How a [TileSource] cuts its map into square tiles. On each zoom level tiles are half as large as
 * on the level before. Columns count from the left and rows from the top.
 *
 * @param projection the projection of the pictures. The map may be shown in another one.
 * @param left left edge of column 0, in projected metres.
 * @param top upper edge of row 0.
 * @param rootSize width and height of a tile on zoom level 0, in projected metres.
 * @param tileSize width and height of a tile's picture in pixels.
 * @param minZoom first level that the source can deliver.
 * @param maxZoom last level that the source can deliver. Closer views enlarge it.
 * @param area the part that has pictures. Nothing is requested outside it.
 */
public class TileGrid(
    public val projection: Projection,
    public val left: Double,
    public val top: Double,
    public val rootSize: Double,
    public val tileSize: Int,
    public val minZoom: Int,
    public val maxZoom: Int,
    public val area: Bounds,
) {
    init {
        require(rootSize > 0.0 && tileSize > 0) { "A tile must have a size" }
        require(minZoom in 0..maxZoom && maxZoom <= MAX_ZOOM) {
            "Zoom levels must lie between 0 and $MAX_ZOOM, but were $minZoom to $maxZoom"
        }
    }

    /** Width and height of a tile in projected metres. */
    public fun tileMetres(zoom: Int): Double = rootSize / (1 shl zoom)

    /** The projected area of one tile. */
    public fun bounds(zoom: Int, column: Int, row: Int): Bounds {
        val size = tileMetres(zoom)
        return Bounds(left + column * size, top - (row + 1) * size, left + (column + 1) * size, top - row * size)
    }

    public companion object {
        public const val MAX_ZOOM: Int = 28

        /** The usual grid of web maps: one Web Mercator tile for the whole world on level 0. */
        public fun webMercator(
            minZoom: Int = 0,
            maxZoom: Int = 19,
            tileSize: Int = 256,
            area: Bounds = WebMercator.bounds,
        ): TileGrid = world(WebMercator, minZoom, maxZoom, tileSize, area)

        /** Longitude and latitude: two tiles side by side for the whole world on level 0. */
        public fun geographic(
            minZoom: Int = 0,
            maxZoom: Int = 18,
            tileSize: Int = 256,
            area: Bounds = Equirectangular.bounds,
        ): TileGrid = world(Equirectangular, minZoom, maxZoom, tileSize, area)

        /** A grid that starts at the top left of everything that [projection] can show. */
        public fun world(
            projection: Projection,
            minZoom: Int = 0,
            maxZoom: Int = 18,
            tileSize: Int = 256,
            area: Bounds = projection.bounds,
        ): TileGrid {
            val all = projection.bounds
            return TileGrid(
                projection, all.minX, all.maxY, minOf(all.width, all.height), tileSize, minZoom, maxZoom, area,
            )
        }
    }
}
