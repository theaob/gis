package aob.gis.map

import aob.gis.projection.Projection
import kotlin.concurrent.Volatile
import kotlin.coroutines.Continuation
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.coroutines.startCoroutine
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * A picture of the world under the lines and items, loaded in tiles as the view needs them.
 *
 * The tiles keep the projection they were made in. Each one is drawn as a fine mesh that follows
 * the projection of the map, so after a projection change the same pictures appear in their new
 * place at once, without loading them again.
 *
 * Until a tile arrives, its area shows a coarser or finer one that is already there. All calls must
 * come from the thread that draws the map.
 *
 * While the layer is not shown, it loads nothing.
 *
 * @param opacity from 0, invisible, to 1.
 * @param cachedTiles how many pictures to keep. A tile of 256 pixels takes 256 KB. If one screen
 *   needs more than this, they are all kept.
 */
public class RasterLayer(
    public val source: TileSource,
    opacity: Float = 1f,
    private val cachedTiles: Int = 256,
) : MapLayer() {
    init {
        this.opacity = opacity
    }

    /**
     * How many screen pixels a pixel of the picture should cover. The default is the sharpest.
     * On a dense screen, its pixel ratio keeps the text on street maps large enough to read.
     */
    public var pixelSize: Float = 1f

    /** Number of tiles on their way. */
    public val loadingTiles: Int get() = loading.size

    /** Why the last tile failed, or null if none has since the last [reload]. */
    public var lastError: Throwable? = null
        private set

    internal var isAttached = false

    private val grid = source.grid
    private var roots = createRoots()
    private val loading = ArrayList<TileLoad>()
    private val withImage = ArrayList<RasterTile>()
    private val wanted = ArrayList<RasterTile>()
    private var frame = 0
    private var geometryVersion = 0
    private var projection: Projection? = null
    private var worldGrid: WorldGrid? = null
    private var slots = TileSlots()

    /** What to draw now: the shape of one tile, filled with the picture of the same or a coarser one. */
    internal val shapes = ArrayList<RasterTile>()
    internal val pictures = ArrayList<RasterTile>()

    /** Forgets all pictures and loads them again, for a source whose content has changed. */
    public fun reload() {
        roots.forEach(::release)
        roots = createRoots()
        loading.clear()
        withImage.clear()
        shapes.clear()
        pictures.clear()
        lastError = null
    }

    internal fun attach(slots: TileSlots) {
        check(!isAttached) { "A raster layer can only be on one map" }
        isAttached = true
        this.slots = slots
    }

    internal fun detach() {
        reload()
        isAttached = false
    }

    internal fun changeProjection(projection: Projection, grid: WorldGrid) {
        this.projection = projection
        worldGrid = grid
        geometryVersion++
    }

    /** Collects finished tiles, decides what this view shows, and requests what is missing. */
    internal fun update(view: MapView, nowMillis: Int) {
        shapes.clear()
        pictures.clear()
        frame++
        collectLoaded(nowMillis)
        if (!isShownAt(view.metresPerPixel)) return
        val worldGrid = worldGrid ?: return
        val visitor = Visitor(view, worldGrid)
        for (root in roots) visitor.visit(root)
        startLoading(visitor, nowMillis)
        if (frame % PRUNE_EVERY_FRAMES == 0) roots.forEach(::prune)
    }

    private fun createRoots(): List<RasterTile> {
        val area = grid.area
        val size = grid.rootSize
        // Rounding must not add a row or column that only touches the area.
        val columns = tileRange((area.minX - grid.left) / size, (area.maxX - grid.left) / size)
        val rows = tileRange((grid.top - area.maxY) / size, (grid.top - area.minY) / size)
        return rows.flatMap { row -> columns.map { column -> RasterTile(null, 0, column, row) } }
    }

    private fun tileRange(from: Double, to: Double): IntRange =
        kotlin.math.floor(from + 1e-6).toInt()..<kotlin.math.ceil(to - 1e-6).toInt()

    private inner class Visitor(private val view: MapView, private val worldGrid: WorldGrid) {
        private val unitsPerPixel = view.metresPerPixel * worldGrid.unitsPerMetre
        private val halfWidth = view.width / 2.0 * unitsPerPixel
        private val halfHeight = view.height / 2.0 * unitsPerPixel
        private val maxTexelUnits = unitsPerPixel * pixelSize * MAX_ENLARGEMENT
        private val isGlobe = view.isGlobe

        /** How much of the globe can be seen, as the square of the sine of half the angle. */
        private val reach = if (isGlobe) sin(view.globeReach / 2).let { it * it } else 0.0
        val centerX = worldGrid.toUnitsX(view.centerX)
        val centerY = worldGrid.toUnitsY(view.centerY)

        fun visit(tile: RasterTile) {
            if (!isInArea(tile)) return
            tile.lastUsed = frame
            updateGeometry(tile)
            if (tile.isHidden) return
            val isPictureOnScreen = isPictureOnScreen(tile)
            if (!isPictureOnScreen && !isCapOnScreen(tile)) return
            // Far out, the first level of a source would need a huge number of tiny tiles.
            val levelsToGo = grid.minZoom - tile.zoom
            val texelUnits = if (isGlobe) tile.texelUnits * shrink(tile) else tile.texelUnits
            if (levelsToGo > 0 && texelUnits / (1 shl levelsToGo) < unitsPerPixel * MIN_REDUCTION) return
            // At a pole, the caps of all columns meet. They need no sharper pictures, which would be very many.
            val isTooCoarse = isPictureOnScreen && texelUnits > maxTexelUnits
            if (tile.zoom < TileGrid.MAX_ZOOM && (levelsToGo > 0 || isTooCoarse)) {
                tile.split().forEach(::visit)
            } else {
                select(tile)
            }
        }

        private fun select(tile: RasterTile) {
            if (tile.zoom <= grid.maxZoom && tile.hasImage) return show(tile, tile)
            var source: RasterTile = tile
            while (source.zoom > grid.maxZoom) source = checkNotNull(source.parent)
            source.lastUsed = frame
            if (!source.hasImage && source !in wanted) wanted += source
            val children = tile.children
            if (children != null && children.all { it.hasImage }) {
                // After a change of projection nothing has visited them yet.
                children.forEach(::updateGeometry)
                for (child in children) if (!child.isHidden && isOnScreen(child)) show(child, child)
                return
            }
            var coarser: RasterTile? = source
            while (coarser != null && !coarser.hasImage) coarser = coarser.parent
            if (coarser != null) show(tile, coarser)
        }

        private fun updateGeometry(tile: RasterTile) {
            if (tile.geometryVersion == geometryVersion) return
            tile.changeGeometry(grid, view.projection, worldGrid)
            tile.geometryVersion = geometryVersion
        }

        private fun show(shape: RasterTile, picture: RasterTile) {
            shape.lastUsed = frame
            picture.lastUsed = frame
            shapes += shape
            pictures += picture
        }

        private fun isInArea(tile: RasterTile): Boolean {
            val size = grid.tileMetres(tile.zoom)
            val minX = grid.left + tile.column * size
            val maxY = grid.top - tile.row * size
            val area = grid.area
            return minX < area.maxX && minX + size > area.minX && maxY > area.minY && maxY - size < area.maxY
        }

        private fun isOnScreen(tile: RasterTile): Boolean = isPictureOnScreen(tile) || isCapOnScreen(tile)

        /** Whether the part between the tile and a pole can be seen, see [RasterTile.hasNorthCap]. */
        private fun isCapOnScreen(tile: RasterTile): Boolean =
            tile.hasNorthCap && distanceToCap(tile, 1) <= reach || tile.hasSouthCap && distanceToCap(tile, -1) <= reach

        /** On the same scale as [reach]. The [side] is 1 for the north and -1 for the south. */
        private fun distanceToCap(tile: RasterTile, side: Int): Double {
            val radians = GlobeCamera.RADIANS_PER_UNIT
            val center = side * centerY * radians
            val area = grid.projection.area
            val edge = (if (side > 0) area.maxY else -area.minY) * GlobeCamera.DEGREES
            val across = maxOf(distanceX(tile) - tile.halfWidth, 0.0) * radians
            // The nearest point of the meridian at the side of the cap. A quarter around the world, it is the pole.
            val nearest = if (across < PI / 2) atan2(sin(center), cos(center) * cos(across)) else PI / 2
            val latitude = maxOf(nearest, edge)
            val up = sin((latitude - center) / 2)
            val aside = sin(across / 2)
            return up * up + aside * aside * cos(center) * cos(latitude)
        }

        private fun isPictureOnScreen(tile: RasterTile): Boolean = if (isGlobe) {
            distanceOnGlobe(tile) <= reach
        } else {
            abs(tile.middleY - centerY) <= tile.halfHeight + halfHeight && distanceX(tile) <= tile.halfWidth + halfWidth
        }

        /** How much smaller the pictures are on the globe than in degrees, where they are largest. */
        private fun shrink(tile: RasterTile): Double =
            sqrt(cos(maxOf(abs(tile.middleY) - tile.halfHeight, 0.0) * GlobeCamera.RADIANS_PER_UNIT))

        /** At most the distance to the nearest point of a tile, on the same scale as [reach]. */
        private fun distanceOnGlobe(tile: RasterTile): Double {
            val radians = GlobeCamera.RADIANS_PER_UNIT
            val up = sin(maxOf(abs(tile.middleY - centerY) - tile.halfHeight, 0.0) * radians / 2)
            val across = sin(maxOf(distanceX(tile) - tile.halfWidth, 0.0) * radians / 2)
            val furthest = minOf((abs(tile.middleY) + tile.halfHeight) * radians, PI / 2)
            return up * up + across * across * cos(centerY * radians) * cos(furthest)
        }

        /** Distance to the nearest copy of the tile, where the world repeats. */
        private fun distanceX(tile: RasterTile): Double {
            val distance = abs(tile.middleX - centerX)
            return if (view.projection.wrapsAround) minOf(distance, abs(WorldGrid.RANGE - distance)) else distance
        }

        fun distance(tile: RasterTile): Double {
            if (isGlobe) return distanceOnGlobe(tile)
            val x = distanceX(tile)
            val y = tile.middleY - centerY
            return x * x + y * y
        }
    }

    /** Starts with the tiles nearest to the middle of the screen. */
    private fun startLoading(visitor: Visitor, nowMillis: Int) {
        while (loading.size < MAX_REQUESTS) {
            val next = wanted
                .filter { it.state == RasterTile.State.NEW || it.state == RasterTile.State.FAILED && nowMillis - it.retryAt >= 0 }
                .minByOrNull(visitor::distance) ?: break
            next.state = RasterTile.State.LOADING
            val load = TileLoad(next)
            loading += load
            val request: suspend () -> RasterImage? = { source.load(next.zoom, next.column, next.row) }
            request.startCoroutine(load)
        }
        wanted.clear()
    }

    private fun collectLoaded(nowMillis: Int) {
        var i = 0
        while (i < loading.size) {
            val load = loading[i]
            val result = load.result
            if (result == null) {
                i++
                continue
            }
            loading.removeAt(i)
            val tile = load.tile
            val error = result.exceptionOrNull()
            val image = result.getOrNull()
            if (error != null) {
                lastError = error
                tile.state = RasterTile.State.FAILED
                tile.retryAt = nowMillis + (FIRST_RETRY_MILLIS shl minOf(tile.failures++, MAX_DOUBLINGS))
            } else if (image == null) {
                tile.state = RasterTile.State.EMPTY
            } else {
                tile.state = RasterTile.State.READY
                tile.image = image
                withImage += tile
            }
        }
        while (withImage.size > cachedTiles) {
            val oldest = withImage.minBy { it.lastUsed }
            // A tile of the last frame is most likely needed for this one.
            if (oldest.lastUsed >= frame - 1) break
            withImage -= oldest
            releaseImage(oldest)
            oldest.state = RasterTile.State.NEW
        }
    }

    /** Removes the parts of the tree that hold nothing and were not visited for some time. */
    private fun prune(tile: RasterTile): Boolean {
        val children = tile.children
        if (children != null && children.map(::prune).all { it }) {
            children.forEach(::release)
            tile.children = null
        }
        return tile.children == null && !tile.hasImage && tile.state != RasterTile.State.LOADING &&
            frame - tile.lastUsed > PRUNE_EVERY_FRAMES
    }

    private fun release(tile: RasterTile) {
        tile.children?.forEach(::release)
        releaseImage(tile)
        if (tile.buffer >= 0) slots.freeBuffers += tile.buffer
        tile.buffer = -1
    }

    private fun releaseImage(tile: RasterTile) {
        tile.image?.close()
        tile.image = null
        if (tile.texture >= 0) slots.freeTextures += tile.texture
        tile.texture = -1
    }

    /** Receives the answer on any thread. The drawing thread looks at [result] in each frame. */
    private class TileLoad(val tile: RasterTile) : Continuation<RasterImage?> {
        @Volatile
        var result: Result<RasterImage?>? = null
        override val context: CoroutineContext get() = EmptyCoroutineContext
        override fun resumeWith(result: Result<RasterImage?>) {
            this.result = result
        }
    }

    private companion object {
        /** Browsers and tile servers do not like more at once. */
        const val MAX_REQUESTS = 8
        const val FIRST_RETRY_MILLIS = 2000
        const val MAX_DOUBLINGS = 5
        const val PRUNE_EVERY_FRAMES = 300

        /** Halfway between two zoom levels, on the scale that doubles each level. */
        const val MAX_ENLARGEMENT = 1.4142135623730951
        const val MIN_REDUCTION = 0.125
    }
}

/** Textures and buffers of tiles that are gone, for a renderer to use again. */
internal class TileSlots {
    val freeTextures = ArrayList<Int>()
    val freeBuffers = ArrayList<Int>()
}
