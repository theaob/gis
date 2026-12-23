package aob.gis.map

import aob.gis.projection.Projection

/** Everything on one map: the view, the line layers from bottom to top, and the moving items. */
public class MapScene(
    public val view: MapView,
    public val lines: List<LineLayer>,
    public val items: MovingItems,
) {
    internal var grid = WorldGrid(view.projection)
        private set

    /**
     * Shows items that are close together as one marker with their number. Null, the default, shows
     * every item. It can be set and removed at any time, from the thread that draws.
     */
    public var clustering: ItemClustering? = null

    init {
        projectAll()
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

    /** Brings [clustering] up to date for a frame, and returns it if there is one. */
    internal fun refreshClustering(nowMillis: Int): ItemClustering? =
        clustering?.also { it.refresh(items, view, grid, nowMillis) }

    private fun projectAll() {
        for (layer in lines) layer.changeProjection(view.projection, grid)
        items.changeProjection(view.projection, grid)
    }
}
