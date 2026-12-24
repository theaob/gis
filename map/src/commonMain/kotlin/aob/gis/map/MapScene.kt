package aob.gis.map

import aob.gis.projection.Projection
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.hypot

/**
 * Everything on one map: the view, the raster layers, the line layers above them, the drawn shapes,
 * the moving items, and their labels if there are any. [layers] has their order, which [moveLayer] changes.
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

    /** The moving items as a layer, for their place, visibility, opacity and zoom range. */
    public val itemLayer: ItemLayer = ItemLayer()

    private val order = ArrayList<MapLayer>(lines).also { it += itemLayer }

    /** Everything on the map from bottom to top. The frames of [highlights] are above all of it. */
    public val layers: List<MapLayer> get() = order

    /** The raster layers from bottom to top. */
    public var rasters: List<RasterLayer> = emptyList()
        private set

    /** The layers with drawn shapes, from bottom to top. */
    public var shapes: List<ShapeLayer> = emptyList()
        private set

    /** True if the item layer is shown in this view. */
    internal val showsItems: Boolean get() = itemLayer.isShownAt(view.metresPerPixel)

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

    /** Draws the outline of the area that a user is selecting. Null, the default, draws none. */
    public var areaSelector: AreaSelector? = null

    init {
        projectAll()
    }

    /**
     * Puts a layer above or below the others.
     *
     * @param index its new place in [layers]. 0 is the bottom.
     */
    public fun moveLayer(layer: MapLayer, index: Int) {
        val before = order.indexOf(layer)
        require(before >= 0) { "The layer is not on this map" }
        require(index in order.indices) { "There is no place $index among ${order.size} layers" }
        order.add(index, order.removeAt(before))
        layersChanged()
    }

    private fun layersChanged() {
        rasters = order.filterIsInstance<RasterLayer>()
        shapes = order.filterIsInstance<ShapeLayer>()
    }

    /**
     * Adds a layer above the raster layers that are there, or at another place among them. The first one
     * goes to the bottom of the map.
     */
    public fun addRaster(layer: RasterLayer, index: Int = rasters.size) {
        layer.attach(tileSlots)
        layer.changeProjection(view.projection, grid)
        val above = rasters.getOrNull(index)
        order.add(if (above != null) order.indexOf(above) else order.indexOfLast { it is RasterLayer } + 1, layer)
        layersChanged()
    }

    /** Takes a layer off the map and frees its pictures. */
    public fun removeRaster(layer: RasterLayer) {
        if (!order.remove(layer)) return
        layersChanged()
        layer.detach()
    }

    /**
     * Adds a layer of shapes, just below the moving items or, with [ShapeLayer.aboveItems], on top of
     * everything. With an [index], it goes to that place among the layers of shapes.
     */
    public fun addShapes(layer: ShapeLayer, index: Int = shapes.size) {
        layer.changeProjection(view.projection, grid)
        val above = shapes.getOrNull(index)
        order.add(
            when {
                above != null -> order.indexOf(above)
                layer.aboveItems -> order.size
                else -> order.indexOf(itemLayer)
            },
            layer,
        )
        layersChanged()
    }

    /** Takes a layer of shapes off the map. */
    public fun removeShapes(layer: ShapeLayer) {
        if (order.remove(layer)) layersChanged()
    }

    /**
     * Returns the topmost shape of [layer] at a pixel, or -1. A shape is hit on its line, with
     * [radius] pixels to spare, and inside if it is filled.
     */
    public fun shapeAt(layer: ShapeLayer, pixelX: Float, pixelY: Float, radius: Float): Int {
        if (!layer.isShownAt(view.metresPerPixel)) return -1
        layer.update()
        return layer.shapeAt(ScreenPlacement(this, 0), pixelX, pixelY, radius)
    }

    /**
     * Shows the map in another projection, from the next frame on.
     *
     * The call returns when everything is projected again. Until then the last frame stays on the
     * screen, and because updates come in on the same thread, none can be lost.
     *
     * @param unfoldMillis if the map shows the globe, how long it takes to become flat. A globe that is
     *   whole on the screen becomes a whole map.
     */
    public fun changeProjection(projection: Projection, unfoldMillis: Int = 0) {
        if (view.isGlobe && unfoldMillis > 0) {
            val (x, y, scale) = view.placeOnFlat(projection, whole = view.isZoomedOut)
            view.unfoldInto(projection)
            globeChange = GlobeChange(view, view.globeBend, 0.0, unfoldMillis, x, y, scale).also { it.next = projection }
            return
        }
        globeChange = null
        view.changeProjection(projection)
        grid = WorldGrid(projection)
        projectAll()
    }

    /** The change between flat and round that is under way, if there is one. */
    private var globeChange: GlobeChange? = null

    /** True if the map shows the globe or is about to, and false while it becomes flat. */
    public val showsGlobe: Boolean get() = view.isGlobe && globeChange?.next == null

    /**
     * Shows the world as a globe, seen from straight above the middle of the screen. The flat map bends
     * into it with the next frames. [changeProjection] goes back to a flat map.
     *
     * Everything on the map stays on it. A smooth ball stands for the earth, without heights.
     *
     * @param bendMillis how long the change takes. 0 shows the globe at once.
     */
    public fun showGlobe(bendMillis: Int = 0) {
        if (showsGlobe) return
        val isWhole = view.isZoomedOut
        if (!view.isGlobe) {
            view.enterGlobe()
            grid = WorldGrid(view.projection, isGlobe = true)
            projectAll()
        }
        val scale = if (isWhole) view.wholeGlobeScale else minOf(view.metresPerPixel, view.wholeGlobeScale)
        val change = GlobeChange(view, view.globeBend, 1.0, bendMillis, view.centerX, view.centerY, scale)
        globeChange = change
        if (bendMillis <= 0) advanceGlobe(0)
    }

    /**
     * Moves a change between flat and round on to this time. [MapRenderer.draw] does this. Call it at the
     * start of each frame if the map is drawn in another way.
     */
    public fun advanceGlobe(nowMillis: Int) {
        val change = globeChange ?: return
        if (!change.advance(nowMillis)) return
        globeChange = null
        change.next?.let(::changeProjection)
    }

    /**
     * Returns the item nearest to a pixel, or -1 if none is within [radius] pixels.
     *
     * @param nowMillis the time that the last frame was drawn with.
     */
    public fun itemAt(pixelX: Float, pixelY: Float, nowMillis: Int, radius: Float): Int {
        if (!showsItems) return -1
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
     * Returns the items inside an area of the screen, by the middle of their symbols.
     *
     * It finds all items that are there, also the ones in a group of [clustering] and the ones that lie under
     * others and are not drawn. Items on the far side of the globe are left out. While [itemLayer] is not shown, there are none.
     *
     * @param nowMillis the time that the last frame was drawn with.
     */
    public fun itemsIn(area: ScreenArea, nowMillis: Int): IntArray {
        if (!showsItems) return IntArray(0)
        val placement = ScreenPlacement(this, nowMillis)
        val records = items.records
        var found = IntArray(256)
        var count = 0
        for (item in 0 until items.capacity) {
            if (!placement.locateRecord(records, item * MovingItems.RECORD_SIZE, Float.POSITIVE_INFINITY)) continue
            if (!area.contains(placement.x, placement.y)) continue
            if (count == found.size) found = found.copyOf(count * 2)
            found[count++] = item
        }
        return found.copyOf(count)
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
        val middleY = originY + (minY + maxY) / 2
        // On the globe, a degree of longitude is shorter away from the equator.
        val share = if (view.isGlobe) cos(middleY * 2 * PI / WorldGrid.RANGE) else 1.0
        val needed = maxOf(
            (maxX - minX) * share / maxOf(view.width - 2 * marginPixels, 1),
            (maxY - minY) / maxOf(view.height - 2 * marginPixels, 1),
        ) / grid.unitsPerMetre
        view.show(
            grid.toMetresX(originX + (minX + maxX) / 2),
            grid.toMetresY(middleY),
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
        for (layer in rasters) layer.changeProjection(view.projection, grid)
        for (layer in shapes) layer.changeProjection(view.projection, grid)
        for (layer in lines) layer.changeProjection(view.projection, grid)
        items.changeProjection(view.projection, grid)
    }
}
