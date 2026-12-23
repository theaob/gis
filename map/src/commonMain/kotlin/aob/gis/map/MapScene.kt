package aob.gis.map

import aob.gis.projection.Projection
import kotlin.math.hypot

/**
 * Everything on one map: the view, the raster layers, the line layers above them, the drawn shapes,
 * the moving items, and their labels if there are any.
 *
 * @param icons the pictures for [MovingItems.setIcon]. [labels] must use the same atlas.
 */
public class MapScene(
    public val view: MapView,
    public val lines: List<LineLayer>,
    public val items: MovingItems,
    public val icons: IconAtlas = IconAtlas(),
    public val labels: ItemLabels? = null,
) {
    internal var grid = WorldGrid(view.projection)
        private set

    private val rasterLayers = ArrayList<RasterLayer>()

    /** The raster layers from bottom to top. */
    public val rasters: List<RasterLayer> get() = rasterLayers

    private val shapeLayers = ArrayList<ShapeLayer>()

    /** The layers with drawn shapes, from bottom to top. */
    public val shapes: List<ShapeLayer> get() = shapeLayers

    /** The items to draw while [clustering] is off. */
    internal val visibleItems = VisibleItems(this)

    /** The items of this frame that are drawn one by one, from bottom to top, after [refreshItems]. */
    internal val drawnItems: IntArray get() = clustering?.singles ?: visibleItems.items
    internal val drawnCount: Int get() = clustering?.singleCount ?: visibleItems.count

    /** Copies of their records, next to each other. */
    internal val drawnRecords: IntArray get() = clustering?.singleRecords ?: visibleItems.records

    internal val tileSlots = TileSlots()

    /**
     * Shows items that are close together as one marker with their number. Null, the default, shows
     * every item. It can be set and removed at any time, from the thread that draws.
     */
    public var clustering: ItemClustering? = null

    /** Shows where each item is heading. Null, the default, shows nothing. */
    public var headings: HeadingLines? = null

    /** Marks some items with a frame. Null, the default, marks none. */
    public var highlights: ItemHighlights? = null
        set(value) {
            require(value == null || (value.items === items && value.icons === icons)) {
                "The highlights belong to another map"
            }
            field = value
        }

    init {
        projectAll()
    }

    /** Adds a layer above the raster layers that are there, or at another place among them. */
    public fun addRaster(layer: RasterLayer, index: Int = rasters.size) {
        layer.attach(tileSlots)
        layer.changeProjection(view.projection, grid)
        rasterLayers.add(index, layer)
    }

    /** Takes a layer off the map and frees its pictures. */
    public fun removeRaster(layer: RasterLayer) {
        if (rasterLayers.remove(layer)) layer.detach()
    }

    /** Adds a layer of shapes above those that are there, or at another place among them. */
    public fun addShapes(layer: ShapeLayer, index: Int = shapes.size) {
        layer.changeProjection(view.projection, grid)
        shapeLayers.add(index, layer)
    }

    /** Takes a layer of shapes off the map. */
    public fun removeShapes(layer: ShapeLayer) {
        shapeLayers.remove(layer)
    }

    /**
     * Returns the topmost shape of [layer] at a pixel, or -1. A shape is hit on its line, with
     * [radius] pixels to spare, and inside if it is filled.
     */
    public fun shapeAt(layer: ShapeLayer, pixelX: Float, pixelY: Float, radius: Float): Int {
        layer.update()
        return layer.shapeAt(ScreenPlacement(this, 0), pixelX, pixelY, radius)
    }

    /**
     * Shows the map in another projection, from the next frame on.
     *
     * The call returns when everything is projected again. Until then the last frame stays on the
     * screen, and because updates come in on the same thread, none can be lost.
     */
    public fun changeProjection(projection: Projection) {
        view.changeProjection(projection)
        grid = WorldGrid(projection)
        projectAll()
    }

    /**
     * Returns the item nearest to a pixel, or -1 if none is within [radius] pixels.
     *
     * @param nowMillis the time that the last frame was drawn with.
     */
    public fun itemAt(pixelX: Float, pixelY: Float, nowMillis: Int, radius: Float): Int {
        val placement = ScreenPlacement(this, nowMillis)
        var nearest = -1
        var limit = radius
        for (item in 0 until items.capacity) {
            if (!placement.locate(item, radius)) continue
            val distance = hypot(placement.x - pixelX, placement.y - pixelY)
            // Of two items at the same place, the later one is drawn on top.
            if (distance <= limit) {
                limit = distance
                nearest = item
            }
        }
        return nearest
    }

    /**
     * Moves the view so that these items are around the middle of the screen, and all on it.
     *
     * The scale only changes if it has to: the view zooms out if the items don't fit, and zooms in
     * if it is further out than [maxMetresPerPixel].
     *
     * @param nowMillis the time that the last frame was drawn with.
     * @param marginPixels room to leave at each side of the screen.
     * @return false, without moving, if the projection can't show any of the items.
     */
    public fun centerOn(
        items: IntArray,
        nowMillis: Int,
        maxMetresPerPixel: Double = Double.POSITIVE_INFINITY,
        marginPixels: Int = 60,
    ): Boolean {
        val records = this.items.records
        var originX = 0
        var originY = 0
        var found = false
        var minX = 0.0
        var maxX = 0.0
        var minY = 0.0
        var maxY = 0.0
        for (item in items) {
            val record = item * MovingItems.RECORD_SIZE
            if (records[record + MovingItems.COLOR] == 0) continue
            if (!found) {
                found = true
                originX = records[record + MovingItems.X]
                originY = records[record + MovingItems.Y]
                minX = Double.POSITIVE_INFINITY
                maxX = Double.NEGATIVE_INFINITY
                minY = Double.POSITIVE_INFINITY
                maxY = Double.NEGATIVE_INFINITY
            }
            val seconds = MovingItems.predictedSeconds(records[record + MovingItems.TIME], nowMillis)
            // Across, the difference may overflow, which picks the nearest copy of the world.
            val x = (records[record + MovingItems.X] - originX) +
                Float.fromBits(records[record + MovingItems.VELOCITY_X]).toDouble() * seconds
            val y = records[record + MovingItems.Y].toDouble() - originY +
                Float.fromBits(records[record + MovingItems.VELOCITY_Y]).toDouble() * seconds
            minX = minOf(minX, x)
            maxX = maxOf(maxX, x)
            minY = minOf(minY, y)
            maxY = maxOf(maxY, y)
        }
        if (!found) return false
        val needed = maxOf(
            (maxX - minX) / maxOf(view.width - 2 * marginPixels, 1),
            (maxY - minY) / maxOf(view.height - 2 * marginPixels, 1),
        ) / grid.unitsPerMetre
        view.show(
            grid.toMetresX(originX + (minX + maxX) / 2),
            grid.toMetresY(originY + (minY + maxY) / 2),
            maxOf(needed, minOf(view.metresPerPixel, maxMetresPerPixel)),
        )
        return true
    }

    /** Brings [clustering] up to date for a frame, and returns it if there is one. */
    internal fun refreshClustering(nowMillis: Int): ItemClustering? =
        clustering?.also { it.refresh(items, view, grid, nowMillis) }

    /**
     * Decides for a frame which items are drawn, and returns [clustering] if there is one. Without
     * it, [visibleItems] has the answer.
     *
     * @param itemSizePixels length of an arrow on the screen, for items without an icon.
     */
    internal fun refreshItems(nowMillis: Int, itemSizePixels: Float, iconScale: Float): ItemClustering? {
        val clustering = refreshClustering(nowMillis)
        if (clustering == null) {
            visibleItems.refresh(nowMillis, itemSizePixels, iconScale)
        } else {
            visibleItems.invalidate()
        }
        return clustering
    }

    private fun projectAll() {
        for (layer in rasterLayers) layer.changeProjection(view.projection, grid)
        for (layer in shapeLayers) layer.changeProjection(view.projection, grid)
        for (layer in lines) layer.changeProjection(view.projection, grid)
        items.changeProjection(view.projection, grid)
    }
}
