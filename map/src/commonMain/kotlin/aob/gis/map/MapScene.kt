package aob.gis.map

import aob.gis.projection.Projection

/**
 * Everything on one map: the view, the raster layers, the line layers above them, and the moving
 * items on top.
 */
public class MapScene(
    public val view: MapView,
    public val lines: List<LineLayer>,
    public val items: MovingItems,
) {
    internal var grid = WorldGrid(view.projection)
        private set

    private val rasterLayers = ArrayList<RasterLayer>()

    /** The raster layers from bottom to top. */
    public val rasters: List<RasterLayer> get() = rasterLayers

    internal val tileSlots = TileSlots()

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

    private fun projectAll() {
        for (layer in rasterLayers) layer.changeProjection(view.projection, grid)
        for (layer in lines) layer.changeProjection(view.projection, grid)
        items.changeProjection(view.projection, grid)
    }
}
