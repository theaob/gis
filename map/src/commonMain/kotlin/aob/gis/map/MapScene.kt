package aob.gis.map

import aob.gis.projection.Projection
import kotlin.math.hypot

/**
 * Everything on one map: the view, the raster layers, the line layers above them, the moving
 * items, and their labels if there are any.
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

    internal val tileSlots = TileSlots()

    /**
     * Shows items that are close together as one marker with their number. Null, the default, shows
     * every item. It can be set and removed at any time, from the thread that draws.
     */
    public var clustering: ItemClustering? = null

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

    /** Brings [clustering] up to date for a frame, and returns it if there is one. */
    internal fun refreshClustering(nowMillis: Int): ItemClustering? =
        clustering?.also { it.refresh(items, view, grid, nowMillis) }

    private fun projectAll() {
        for (layer in rasterLayers) layer.changeProjection(view.projection, grid)
        for (layer in lines) layer.changeProjection(view.projection, grid)
        items.changeProjection(view.projection, grid)
    }
}
