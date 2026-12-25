package aob.gis.raster

import aob.gis.geometry.Bounds
import aob.gis.map.PixelImage
import aob.gis.map.RasterImage
import aob.gis.map.TileGrid
import aob.gis.map.TileSource
import aob.gis.projection.AzimuthalEquidistant
import kotlin.math.PI
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.min
import kotlin.math.sin
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds

/**
 * What several observers or antennas see together. A place counts as seen if at least one of them sees it.
 *
 * It only looks at the finished [viewsheds], so changing one of them costs nothing for the others. They can have
 * different heights, radii, beams and cell sizes, and stand up to 10,000 km from the first one.
 */
public class JointViewshed(public val viewsheds: List<Viewshed>) {
    init {
        require(viewsheds.isNotEmpty()) { "Nobody sees anything together without a viewshed" }
    }

    /**
     * Whether at least one of them sees something at this height. [Sight.HIDDEN] means that none of those does that
     * reach the place, and [Sight.UNKNOWN] that none reaches it, or that heights are missing.
     */
    public fun sight(
        longitude: Double, latitude: Double, targetHeight: Double = 0.0, reference: HeightReference = HeightReference.GROUND,
    ): Sight {
        val cells = IntArray(viewsheds.size) { viewsheds[it].cellAt(longitude, latitude) }
        return sight(viewsheds, cells, targetHeight.toFloat(), reference)
    }

    /** How many of them see something at this height. */
    public fun count(
        longitude: Double, latitude: Double, targetHeight: Double = 0.0, reference: HeightReference = HeightReference.GROUND,
    ): Int = viewsheds.count { it.sight(longitude, latitude, targetHeight, reference) == Sight.VISIBLE }

    /**
     * How much land they see together. It runs as [Viewshed.of] does.
     *
     * @param samples places to look at from each observer to the edge. More make the estimate better, but there are never
     *   more than the viewshed has cells.
     */
    public suspend fun area(
        targetHeight: Double = 0.0, reference: HeightReference = HeightReference.GROUND, samples: Int = 400,
    ): JointArea = area(targetHeight, reference, samples, SLICE)

    internal suspend fun area(targetHeight: Double, reference: HeightReference, samples: Int, slice: Duration): JointArea {
        require(samples > 0) { "There must be at least one sample, but not $samples" }
        enterWorkThread()
        val breaks = Breaks(slice)
        val target = targetHeight.toFloat()
        val seen = DoubleArray(viewsheds.size + 1)
        var unknown = 0.0
        val cells = IntArray(viewsheds.size)
        for (viewshed in viewsheds) {
            // Each one looks at its own cells. A place that several of them reach is shared between them, so it counts once.
            val step = ceil(viewshed.reach / samples.toDouble()).toInt()
            val overlay = Overlay(viewsheds, viewshed.projection)
            val steps = viewshed.reach / step
            for (top in steps downTo -steps step BLOCK) for (left in -steps..steps step BLOCK) {
                val metres = step * viewshed.cellSize
                overlay.move(left * metres, top * metres, BLOCK * metres)
                for (y in top downTo maxOf(top - BLOCK + 1, -steps)) {
                    overlay.moveToRow((top - y).toDouble() / BLOCK)
                    for (x in left..minOf(left + BLOCK - 1, steps)) {
                        if (!viewshed.isInside(x * step, y * step)) continue
                        val reached = maxOf(overlay.cells((x - left).toDouble() / BLOCK, cells), 1)
                        val share = metres * metres / reached
                        val count = cells.indices.count { cells[it] >= 0 && viewsheds[it].sight(cells[it], target, reference) == Sight.VISIBLE }
                        if (count > 0 || sight(viewsheds, cells, target, reference) == Sight.HIDDEN) seen[count] += share else unknown += share
                    }
                }
                breaks.rest()
            }
        }
        return JointArea(seen.asList(), unknown)
    }

    /**
     * One picture of it for a [aob.gis.map.RasterLayer]. Each place has the colour of the lowest target that anyone sees there. The
     * colour for hidden places comes from the [style], and is for those where nobody sees any of them.
     *
     * @param showsOverlap true to make the colour stronger with everyone else who sees that target too, as if their pictures lay
     *   on top of each other.
     */
    public fun picture(
        targets: List<ViewshedTarget>, reference: HeightReference = HeightReference.GROUND, style: ViewshedStyle = ViewshedStyle(),
        showsOverlap: Boolean = false,
    ): TileSource {
        require(targets.isNotEmpty()) { "A picture needs at least one target" }
        val pixels = targets.sortedBy { it.height }.map { target ->
            var clear = 1f
            target.height to viewsheds.map {
                if (showsOverlap || clear == 1f) clear *= 1 - target.opacity
                pixel(target.rgb, 1 - clear)
            }
        }
        return JointPicture(viewsheds, pixels, reference, style.hidden)
    }

    internal companion object {
        /** Places to each side that are looked up together. */
        private const val BLOCK = 64
        private val SLICE = 8.milliseconds

        /** @param cells the one of each viewshed at the same place, or -1 if it doesn't reach that far. */
        fun sight(viewsheds: List<Viewshed>, cells: IntArray, target: Float, reference: HeightReference): Sight {
            var result: Sight? = null
            for (i in cells.indices) {
                if (cells[i] < 0) continue
                val sight = viewsheds[i].sight(cells[i], target, reference)
                if (sight == Sight.VISIBLE) return sight
                if (result != Sight.UNKNOWN) result = sight
            }
            return result ?: Sight.UNKNOWN
        }
    }
}

/**
 * Square metres that a [JointViewshed] reaches. Land that several of them reach counts once.
 *
 * @param seenBy the land that exactly that many see. The first number is what nobody sees.
 * @param unknown where heights are missing.
 */
public class JointArea internal constructor(public val seenBy: List<Double>, public val unknown: Double) {
    /** What at least [count] of them see. */
    public fun seenByAtLeast(count: Int): Double = seenBy.drop(count).sum()

    /** Everything that they reach, seen or not. */
    public val total: Double get() = seenBy.sum() + unknown
}

/** Finds the cells of several viewsheds below a square of places on a plane. */
private class Overlay(private val viewsheds: List<Viewshed>, private val plane: AzimuthalEquidistant) {
    // Across a square, the way from one plane to another is so even that its corners are enough. For each viewshed, they are
    // counted in its cells, from its own north west corner.
    private val corners = Array(viewsheds.size) { DoubleArray(8) }
    private val isNear = BooleanArray(viewsheds.size)
    private val row = Array(viewsheds.size) { DoubleArray(4) }

    /** @param left metres on the plane, as [top] and the [width] of the square. */
    fun move(left: Double, top: Double, width: Double) {
        val places = doubleArrayOf(left, top, left + width, top, left, top - width, left + width, top - width)
        plane.inverse(places, 0, places, 0, 4)
        for ((i, viewshed) in viewsheds.withIndex()) {
            val corners = corners[i]
            viewshed.projection.forward(places, 0, corners, 0, 4)
            // Farther away, none of the square can be inside. Not a number is farther than anything.
            isNear[i] = (0..6 step 2).all { hypot(corners[it], corners[it + 1]) <= viewshed.radius + 1.5 * width }
            for (axis in 0..6 step 2) {
                corners[axis] = corners[axis] / viewshed.cellSize + viewshed.reach + 0.5
                corners[axis + 1] = viewshed.reach + 0.5 - corners[axis + 1] / viewshed.cellSize
            }
        }
    }

    /** @param down from 0 at the upper edge of the square to 1. */
    fun moveToRow(down: Double) {
        for (i in row.indices) if (isNear[i]) for (axis in 0..1) {
            val corners = corners[i]
            val start = corners[axis] + (corners[4 + axis] - corners[axis]) * down
            row[i][axis] = start
            row[i][2 + axis] = corners[2 + axis] + (corners[6 + axis] - corners[2 + axis]) * down - start
        }
    }

    /** Fills in the cell of each viewshed, or -1 if it doesn't reach this place. @return how many do. */
    fun cells(right: Double, target: IntArray): Int {
        var count = 0
        for (i in row.indices) {
            target[i] = -1
            if (!isNear[i]) continue
            val viewshed = viewsheds[i]
            val line = row[i]
            val x = floor(line[0] + line[2] * right).toInt() - viewshed.reach
            val y = viewshed.reach - floor(line[1] + line[3] * right).toInt()
            if (!viewshed.isInside(x, y)) continue
            target[i] = viewshed.cell(x, y)
            count++
        }
        return count
    }
}

/**
 * Draws viewsheds as one.
 *
 * @param targets the heights from the lowest to the highest. Each has a pixel for one viewer, for two, and so on.
 */
internal class JointPicture(
    private val viewsheds: List<Viewshed>,
    private val targets: List<Pair<Double, List<IntArray>>>,
    private val reference: HeightReference,
    private val hiddenPixel: IntArray,
) : TileSource {
    // The plane of the first one, on which its cells are the pixels of the last level if none has smaller ones.
    private val plane = viewsheds[0].projection
    private val cellSize = viewsheds.minOf { it.cellSize }

    override val grid: TileGrid = run {
        val areas = viewsheds.map { viewshed ->
            val middle = DoubleArray(2)
            plane.forward(doubleArrayOf(viewshed.longitude, viewshed.latitude), 0, middle, 0, 1)
            // Away from the middle of the plane, circles become wider.
            val angle = min(hypot(middle[0], middle[1]) / EARTH_RADIUS, PI / 2)
            val edge = (viewshed.reach + 0.5) * viewshed.cellSize * (if (angle == 0.0) 1.0 else angle / sin(angle))
            Bounds(middle[0] - edge, middle[1] - edge, middle[0] + edge, middle[1] + edge)
        }.filterNot { it.minX.isNaN() }
        val all = areas.reduce { a, b -> Bounds(min(a.minX, b.minX), min(a.minY, b.minY), maxOf(a.maxX, b.maxX), maxOf(a.maxY, b.maxY)) }
        val cells = ceil(maxOf(all.width, all.height) / cellSize - 1e-6)
        val levels = generateSequence(0) { it + 1 }.first { TILE_SIZE.toDouble() * (1 shl it) >= cells }
        TileGrid(plane, all.minX, all.maxY, (TILE_SIZE shl levels) * cellSize, TILE_SIZE, 0, levels, all)
    }

    override suspend fun load(zoom: Int, column: Int, row: Int): RasterImage {
        enterWorkThread()
        val cells = 1 shl (grid.maxZoom - zoom)
        // At most four by four cells stand for one pixel. The places are in the middle of cells.
        val across = min(cells, 4)
        val step = cells / across
        val pixels = IntArray(TILE_SIZE * TILE_SIZE)
        val heights = FloatArray(targets.size) { targets[it].first.toFloat() }
        val overlay = Overlay(viewsheds, plane)
        val bounds = grid.bounds(zoom, column, row)
        val width = bounds.width / BLOCKS
        val found = IntArray(viewsheds.size)
        for (top in 0 until BLOCKS) for (left in 0 until BLOCKS) {
            overlay.move(bounds.minX + left * width, bounds.maxY - top * width, width)
            // Four sums for each pixel in a line of the block.
            val line = IntArray(4 * BLOCK)
            for (y in 0 until BLOCK) {
                line.fill(0)
                for (sampleY in 0 until across) {
                    overlay.moveToRow((y * cells + sampleY * step + step / 2 + 0.5) / (BLOCK * cells))
                    for (x in 0 until BLOCK) for (sampleX in 0 until across) {
                        if (overlay.cells((x * cells + sampleX * step + step / 2 + 0.5) / (BLOCK * cells), found) == 0) continue
                        val pixel = pixel(found, heights) ?: continue
                        for (channel in 0..3) line[4 * x + channel] += pixel[channel]
                    }
                }
                for (x in 0 until BLOCK) {
                    var pixel = 0
                    for (channel in 0..3) pixel = pixel or (line[4 * x + channel] / (across * across) shl 8 * channel)
                    pixels[(top * BLOCK + y) * TILE_SIZE + left * BLOCK + x] = pixel
                }
            }
        }
        return PixelImage(TILE_SIZE, TILE_SIZE, pixels)
    }

    /** The colour of one place, or null if it stays clear. */
    private fun pixel(cells: IntArray, heights: FloatArray): IntArray? {
        var isKnown = true
        for (i in heights.indices) {
            var count = 0
            for (j in cells.indices) {
                if (cells[j] < 0) continue
                val sight = viewsheds[j].sight(cells[j], heights[i], reference)
                if (sight == Sight.VISIBLE) count++ else if (sight == Sight.UNKNOWN) isKnown = false
            }
            if (count > 0) return targets[i].second[count - 1]
        }
        return if (isKnown) hiddenPixel else null
    }

    private companion object {
        const val TILE_SIZE = 256

        /** Pixels to each side whose places are looked up together. */
        const val BLOCK = 32
        const val BLOCKS = TILE_SIZE / BLOCK
        const val EARTH_RADIUS = 6_371_000.0
    }
}
