package aob.gis.raster

import aob.gis.projection.Geodesic
import aob.gis.projection.AzimuthalEquidistant
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.sin
import kotlin.math.cos
import kotlin.math.sqrt
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.TimeSource

/** What the height of a target is measured from. */
public enum class HeightReference {
    /** The ground below the target, so it follows the land. */
    GROUND,

    /** The sea, as the altitude of an aircraft. What would be inside a mountain is hidden. */
    SEA,
}

/**
 * Everything that can be seen from one place, up to some distance. Make one with [of], and show it on
 * a map with [picture].
 *
 * It keeps how high something must be above the ground to be seen, so one viewshed answers for every
 * height of the target. It keeps the heights of the land too, so [within] can turn an antenna without
 * looking at the land again.
 */
public class Viewshed private constructor(
    /** Where the observer is. */
    public val longitude: Double,
    public val latitude: Double,
    /** Metres of the eye or antenna above the ground. */
    public val observerHeight: Double,
    /** Metres above sea level of the ground below the observer. */
    public val groundHeight: Double,
    /** Metres from the observer to the edge. */
    public val radius: Double,
    /** Metres from one calculated place to the next, to the east and to the north. */
    public val cellSize: Double,
    /** Cells from the observer to each side. */
    internal val reach: Int,
    /** For each cell from the north west, see [SightRays.needed]. */
    private val needed: FloatArray,
    /** Metres above sea level of the ground in each cell. */
    private val heights: FloatArray,
    /** See [Refraction.drop]. */
    private val drop: Double,
    /** What the antenna covers. Without [within], everything. */
    public val beam: AntennaBeam = AntennaBeam(),
) {
    internal val projection = AzimuthalEquidistant(longitude, latitude)

    /** Number of cells from west to east, and from north to south. */
    internal val size: Int get() = 2 * reach + 1

    /**
     * What an antenna at the same place and height sees with this [beam]. What lies beside the beam
     * counts as outside, as beyond the radius, and what lies above or below it is [Sight.HIDDEN].
     *
     * It takes no time, and the beam that this viewshed has already makes no difference.
     */
    public fun within(beam: AntennaBeam): Viewshed =
        Viewshed(longitude, latitude, observerHeight, groundHeight, radius, cellSize, reach, needed, heights, drop, beam)

    /**
     * Metres above the ground that something needs at a place to be seen, over the known heights. 0 if
     * the ground itself can be seen, and null where the height is not known, outside the radius or
     * beside the beam. Above [beamTop], nothing is seen even so.
     */
    public fun neededHeight(longitude: Double, latitude: Double): Double? {
        val cell = cellAt(longitude, latitude)
        val value = if (cell < 0) Float.NaN else needed[cell]
        if (value.isNaN()) return null
        val bottom = beam.lowSlope?.let { beamHeight(cell, it) } ?: 0.0
        return max(bottom, (if (value < 0) -1f - value else value).toDouble())
    }

    /**
     * Metres above the ground where the beam ends at a place, infinite without a limit. Below zero, the
     * land rises above the beam. Null where [neededHeight] is.
     */
    public fun beamTop(longitude: Double, latitude: Double): Double? {
        val cell = cellAt(longitude, latitude)
        if (cell < 0 || needed[cell].isNaN()) return null
        return beam.highSlope?.let { beamHeight(cell, it) } ?: Double.POSITIVE_INFINITY
    }

    /** Whether something can be seen that is [targetHeight] metres above the [reference]. */
    public fun sight(
        longitude: Double, latitude: Double, targetHeight: Double = 0.0, reference: HeightReference = HeightReference.GROUND,
    ): Sight {
        val cell = cellAt(longitude, latitude)
        return if (cell < 0) Sight.UNKNOWN else sight(cell, targetHeight.toFloat(), reference)
    }

    internal fun sight(cell: Int, targetHeight: Float, reference: HeightReference): Sight {
        if (reference == HeightReference.GROUND) return sight(cell, targetHeight)
        val height = targetHeight - heights[cell]
        val isInside = beam.covers(cell % size - reach, reach - cell / size)
        // An unknown height is no number, which is not below 0 either.
        return if (height < 0 && isInside) Sight.HIDDEN else sight(cell, height)
    }

    /** @param targetHeight above the ground. */
    private fun sight(cell: Int, targetHeight: Float): Sight {
        val value = needed[cell]
        return when {
            !beam.covers(cell % size - reach, reach - cell / size) -> Sight.UNKNOWN
            !value.isNaN() && !isInBeam(cell, targetHeight) -> Sight.HIDDEN
            value >= 0f -> if (value <= targetHeight) Sight.VISIBLE else Sight.HIDDEN
            // Something on the way is not known. NaN also ends here.
            -1f - value > targetHeight -> Sight.HIDDEN
            else -> Sight.UNKNOWN
        }
    }

    /** Whether the target is between the lower and the upper edge of the beam. */
    private fun isInBeam(cell: Int, targetHeight: Float): Boolean {
        val low = beam.lowSlope
        val high = beam.highSlope
        return (low == null || targetHeight >= beamHeight(cell, low) - SAME_HEIGHT) &&
            (high == null || targetHeight <= beamHeight(cell, high) + SAME_HEIGHT)
    }

    /** Metres above the ground of a ray that leaves the antenna with this slope. */
    private fun beamHeight(cell: Int, slope: Double): Double {
        val distance = hypot((cell % size - reach).toDouble(), (reach - cell / size).toDouble()) * cellSize
        return groundHeight + observerHeight + slope * distance + distance * distance * drop - heights[cell]
    }

    /** Square metres inside the radius and the sides of the beam where something of this height is [Sight.VISIBLE], [Sight.HIDDEN] or [Sight.UNKNOWN]. */
    public fun area(sight: Sight, targetHeight: Double = 0.0, reference: HeightReference = HeightReference.GROUND): Double {
        val target = targetHeight.toFloat()
        var count = 0
        for (y in -reach..reach) for (x in -reach..reach) {
            if (isInside(x, y) && sight(cell(x, y), target, reference) == sight) count++
        }
        return count * cellSize * cellSize
    }

    /** A picture of it for a [aob.gis.map.RasterLayer]. */
    public fun picture(targetHeight: Double = 0.0, style: ViewshedStyle = ViewshedStyle()): ViewshedPicture =
        ViewshedPicture(this, JointPicture(listOf(this), listOf(targetHeight to listOf(style.visible)), HeightReference.GROUND, style.hidden))

    /**
     * A picture for several heights at once. Each place has the colour of the lowest target that can be
     * seen there. The colour for hidden places comes from the [style], and is for those where none can be seen.
     */
    public fun picture(
        targets: List<ViewshedTarget>, reference: HeightReference = HeightReference.GROUND, style: ViewshedStyle = ViewshedStyle(),
    ): ViewshedPicture = ViewshedPicture(this, JointViewshed(listOf(this)).picture(targets, reference, style))

    /** Whether a cell lies inside the radius and the sides of the beam. @param x cells to the east, and [y] to the north. */
    internal fun isInside(x: Int, y: Int): Boolean {
        val square = x.toDouble() * x + y.toDouble() * y
        return square * cellSize * cellSize <= radius * radius && beam.covers(x, y)
    }

    internal fun cell(x: Int, y: Int) = (reach - y) * size + reach + x

    internal fun cellAt(longitude: Double, latitude: Double): Int {
        val way = Geodesic.between(this.longitude, this.latitude, longitude, latitude)
        if (!(way.distance <= radius)) return -1
        val x = floor(way.distance * sin(way.bearing * PI / 180) / cellSize + 0.5).toInt()
        val y = floor(way.distance * cos(way.bearing * PI / 180) / cellSize + 0.5).toInt()
        return if (beam.covers(x, y)) cell(x, y) else -1
    }

    public companion object {
        /** The largest radius in metres. Radar sees no farther along the ground. */
        public const val MAX_RADIUS: Double = 500_000.0

        /** Cells from the observer to the edge. 3000 x 3000 cells take 72 MB while it is calculated. */
        public const val MAX_CELLS: Int = 1500

        /** Cells whose heights are read at once, to each side. */
        private const val BATCH = 64

        /** How long a browser may stand still. */
        private val SLICE = 8.milliseconds

        /**
         * Finds out what can be seen. The cells are as large as the steps of the finest file nearby. If
         * more than 1,500 would lie between the observer and the edge, they are larger, and their
         * heights are averages.
         *
         * On the desktop it works on another thread, and resumes there. In a browser it takes short
         * breaks, so that the page goes on.
         *
         * @param observerHeight metres of the eye or antenna above the ground.
         * @param radius metres, at most [MAX_RADIUS].
         * @param maxCells cells from the observer to the edge, at most [MAX_CELLS]. Fewer are faster and
         *   coarser, for example while the observer follows the pointer.
         * @return null if the height of the ground at the observer is not known.
         */
        public suspend fun of(
            terrain: DtedSource, longitude: Double, latitude: Double, observerHeight: Double, radius: Double,
            refraction: Refraction = Refraction.LIGHT, maxCells: Int = MAX_CELLS,
        ): Viewshed? = of(terrain, longitude, latitude, observerHeight, radius, refraction, SLICE, maxCells)

        internal suspend fun of(
            terrain: DtedSource, longitude: Double, latitude: Double, observerHeight: Double, radius: Double,
            refraction: Refraction, slice: Duration, maxCells: Int = MAX_CELLS,
        ): Viewshed? {
            require(radius > 0 && radius <= MAX_RADIUS) { "A radius must be above 0 and at most 500 km, but was $radius" }
            require(maxCells in 1..MAX_CELLS) { "There can be 1 to $MAX_CELLS cells to the edge, but not $maxCells" }
            require(observerHeight >= 0) { "The observer can't be below the ground" }
            val ground = terrain.heightAt(longitude, latitude) ?: return null
            val spacing = terrain.finestSpacing(placesInside(longitude, latitude, radius)) ?: return null
            val cellSize = max(spacing, radius / maxCells)
            val reach = ceil(radius / cellSize - 1e-9).toInt()
            val breaks = Breaks(slice)
            val heights = heights(terrain, longitude, latitude, cellSize, reach, breaks, isReduced = cellSize > spacing)
            enterWorkThread()
            val rays = SightRays(heights, reach, cellSize, radius, ground + observerHeight, refraction.drop)
            for (ray in -reach..reach) {
                rays.trace(ray)
                breaks.rest()
            }
            return Viewshed(longitude, latitude, observerHeight, ground, radius, cellSize, reach, rays.needed, heights, refraction.drop)
        }

        /** Places all over the circle, to find the files there. */
        private fun placesInside(longitude: Double, latitude: Double, radius: Double): DoubleArray {
            val rings = ceil(radius / 50_000).toInt()
            val places = doubleArrayOf(longitude, latitude).toMutableList()
            for (ring in 1..rings) for (bearing in 0 until 360 step 5) {
                places += destination(longitude, latitude, bearing.toDouble(), radius * ring / rings).asList()
            }
            return places.toDoubleArray()
        }

        /** The heights of all cells, row by row from the north west. */
        private suspend fun heights(
            terrain: DtedSource, longitude: Double, latitude: Double, cellSize: Double, reach: Int, breaks: Breaks,
            isReduced: Boolean,
        ): FloatArray {
            val size = 2 * reach + 1
            val heights = FloatArray(size * size)
            val corners = DoubleArray(8)
            // Files are read by columns, so the batches go from north to south, and then to the east.
            for (left in 0 until size step BATCH) for (top in 0 until size step BATCH) {
                val width = minOf(BATCH, size - left)
                val height = minOf(BATCH, size - top)
                val places = DoubleArray(2 * width * height)
                fun place(column: Int, row: Int, target: DoubleArray, at: Int) {
                    val x = (column - reach) * cellSize
                    val y = (reach - row) * cellSize
                    Geodesic.destination(longitude, latitude, atan2(x, y) * 180 / PI, hypot(x, y), target, at)
                }
                for (corner in 0..3) place(left + corner % 2 * BATCH, top + corner / 2 * BATCH, corners, corner)
                // Across a batch, longitude and latitude change so evenly that its corners are enough, but
                // not close to a pole or at longitude 180.
                val isEven = (2..6 step 2).all { abs(corners[it] - corners[0]) < 1 } && abs(corners[1]) < 85
                for (row in 0 until height) for (column in 0 until width) {
                    val at = row * width + column
                    if (!isEven) {
                        place(left + column, top + row, places, at)
                        continue
                    }
                    val x = column.toDouble() / BATCH
                    val y = row.toDouble() / BATCH
                    for (axis in 0..1) {
                        val north = corners[axis] + (corners[2 + axis] - corners[axis]) * x
                        val south = corners[4 + axis] + (corners[6 + axis] - corners[4 + axis]) * x
                        places[2 * at + axis] = north + (south - north) * y
                    }
                }
                val found = terrain.heightsAt(places, if (isReduced) cellSize else 0.0)
                for (row in 0 until height) found.copyInto(heights, (top + row) * size + left, row * width, (row + 1) * width)
                breaks.rest()
            }
            return heights
        }
    }
}

/**
 * Reminds long work to let others have a turn.
 *
 * @param slice how long it works between two breaks. If the others take longer than that, for example to
 *   draw a slow map, the work gets as much time as they do, but not so much that the page stands still.
 */
internal class Breaks(private val slice: Duration) {
    private var length = slice
    private var start = TimeSource.Monotonic.markNow()

    suspend fun rest() {
        if (start.elapsedNow() < length) return
        val stop = TimeSource.Monotonic.markNow()
        pause()
        length = maxOf(slice, minOf(stop.elapsedNow(), LONGEST_SLICE))
        start = TimeSource.Monotonic.markNow()
    }

    private companion object {
        val LONGEST_SLICE = 100.milliseconds
    }
}

/**
 * Follows rays from the middle of a square of heights to each cell on its edge. A cell gets its answer
 * from the ray that passes closest to its middle, which is never more than half a cell away.
 *
 * It takes about as long as looking at each cell twice, while a ray to every single cell would take
 * hundreds of times longer. This is known as the R2 method (Franklin and Ray 1994).
 *
 * @param heights row by row from the north west, `NaN` where unknown.
 * @param reach cells from the middle to each side.
 * @param eye metres above sea level.
 * @param drop see [Refraction.drop].
 */
internal class SightRays(
    private val heights: FloatArray,
    private val reach: Int,
    private val cellSize: Double,
    radius: Double,
    private val eye: Double,
    private val drop: Double,
) {
    private val size = 2 * reach + 1
    private val middle = reach * size + reach
    private val farthest = radius / cellSize

    /**
     * Metres above the ground that something needs in each cell to be seen. If a height on the way is
     * not known, it is -1 minus that number. `NaN` where the height of the cell is not known.
     */
    val needed = FloatArray(size * size) { Float.NaN }.also { it[middle] = 0f }

    /** One divided by each number of steps, because dividing is slow. */
    private val shares = DoubleArray(reach + 1) { 1.0 / it }

    /** Follows the rays to four cells, one on each side of the square. @param end from -[reach] to [reach]. */
    fun trace(end: Int) {
        trace(end, 1, size)
        trace(end, -1, size)
        trace(end, size, 1)
        trace(end, -size, 1)
    }

    /** @param along what one step away from the middle adds to the number of a cell, and [across] one to the side. */
    private fun trace(end: Int, along: Int, across: Int) {
        val aside = end.toDouble() / reach
        // To the other side of the middle, everything is mirrored. That keeps the numbers positive.
        val sideways = abs(aside)
        val beside = if (end < 0) -across else across
        val stretch = sqrt(1 + aside * aside)
        val metres = stretch * cellSize
        val dropPerStep = metres * drop
        val perMetre = 1 / metres
        // Half of the distance to the next ray, after one step.
        val share = 0.5 / reach + 1e-12
        // One more, because the cell next to the ray can be closer.
        val steps = minOf(reach, (farthest / stretch).toInt() + 1)
        val last = farthest * farthest
        var steepest = Double.NEGATIVE_INFINITY
        var hasGap = false
        for (step in 1..steps) {
            val side = sideways * step
            val low = side.toInt()
            val offset = side - low
            val at = middle + step * along + low * beside
            val lowGround = heights[at]
            // On its own line, a ray needs no neighbour, and at the edge there is none.
            val highGround = if (offset == 0.0) lowGround else heights[at + beside]
            val isHigh = offset >= 0.5
            if ((if (isHigh) 1 - offset else offset) <= share * step) {
                val near = if (isHigh) low + 1 else low
                val square = step.toDouble() * step + near.toDouble() * near
                val ground = if (isHigh) highGround else lowGround
                if (square <= last && !ground.isNaN()) {
                    val distance = sqrt(square) * cellSize
                    val need = eye + steepest * distance + distance * distance * drop - ground
                    val rounded = if (need > SAME_HEIGHT) need.toFloat() else 0f
                    needed[if (isHigh) at + beside else at] = if (hasGap) -1f - rounded else rounded
                }
            }
            val ground = lowGround + (highGround - lowGround) * offset
            if (ground.isNaN()) {
                hasGap = true
            } else {
                val slope = (ground - eye) * perMetre * shares[step] - dropPerStep * step
                if (slope > steepest) steepest = slope
            }
        }
    }
}
