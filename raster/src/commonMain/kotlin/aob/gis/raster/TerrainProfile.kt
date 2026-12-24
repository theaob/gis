package aob.gis.raster

import aob.gis.projection.Geodesic
import kotlin.math.ceil
import kotlin.math.max

/** The ground along a line, from [DtedSource] heights at equal steps. Make one with [of]. */
public class TerrainProfile private constructor(
    /** Where the heights were taken, as `longitude, latitude` pairs. */
    public val places: DoubleArray,
    /** Metres from the start to each place, along the shortest way over the earth. */
    public val distances: DoubleArray,
    /** Metres above sea level at each place, or `NaN` where none is known. */
    public val heights: FloatArray,
    /** True if the line has no corners, so that [lineOfSight] works. */
    public val isStraight: Boolean,
) {
    /** Number of places. */
    public val size: Int get() = heights.size
    public val length: Double get() = distances.last()

    /** The lowest and the highest height, or null if none is known. */
    public val range: ClosedFloatingPointRange<Double>?
    /** Metres up and down on the way. Gaps are left out. */
    public val climb: Double
    public val descent: Double

    init {
        var lowest = Float.POSITIVE_INFINITY
        var highest = Float.NEGATIVE_INFINITY
        var up = 0.0
        var down = 0.0
        for (i in heights.indices) {
            val height = heights[i]
            if (height.isNaN()) continue
            lowest = minOf(lowest, height)
            highest = maxOf(highest, height)
            if (i == 0 || heights[i - 1].isNaN()) continue
            val step = height - heights[i - 1]
            if (step > 0) up += step else down -= step
        }
        range = if (lowest > highest) null else lowest.toDouble()..highest.toDouble()
        climb = up
        descent = down
    }

    /**
     * Whether something at the end of the line can be seen from its start.
     *
     * @param observerHeight metres of the eye or antenna above the ground.
     * @param targetHeight metres of the target above the ground.
     * @return null if the height of the ground at the start or the end is not known.
     */
    public fun lineOfSight(
        observerHeight: Double, targetHeight: Double, refraction: Refraction = Refraction.LIGHT,
    ): LineOfSight? {
        require(isStraight) { "A line of sight has no corners" }
        if (heights.first().isNaN() || heights.last().isNaN()) return null
        return LineOfSight(this, observerHeight, targetHeight, refraction)
    }

    public companion object {
        private const val MAX_PLACES = 8192

        /**
         * Reads the ground along the shortest ways between points.
         *
         * The steps are a quarter of those of the finest file near the line, so that no ridge is cut off. A
         * line with more than 8,000 of them gets longer steps, and averages of the heights.
         *
         * @param points two or more `longitude, latitude` pairs.
         */
        public suspend fun of(terrain: DtedSource, points: DoubleArray): TerrainProfile {
            require(points.size >= 4 && points.size % 2 == 0) { "A profile needs two points" }
            val legs = List(points.size / 2 - 1) {
                Geodesic.between(points[2 * it], points[2 * it + 1], points[2 * it + 2], points[2 * it + 3])
            }
            val length = legs.sumOf { it.distance }
            // Looks for files at least every 50 km, which is less than the size of a file except near the poles.
            val spacing = terrain.finestSpacing(along(points, legs.map { it.distance to it.bearing }, 50_000.0).first)
            val step = max((spacing ?: length) / 4, length / MAX_PLACES)
            val (places, distances) = along(points, legs.map { it.distance to it.bearing }, step)
            // Averages would flatten the land, so they are only for steps that skip heights of the files.
            val heights = terrain.heightsAt(places, if (spacing != null && step > spacing) step else 0.0)
            return TerrainProfile(places, distances, heights, legs.size == 1)
        }

        /** Places on the way with at most [step] metres between them, and how far each one is from the start. */
        private fun along(points: DoubleArray, legs: List<Pair<Double, Double>>, step: Double): Pair<DoubleArray, DoubleArray> {
            val steps = legs.map { (distance) -> if (step > 0) ceil(distance / step - 1e-9).toInt().coerceAtLeast(1) else 1 }
            val count = steps.sum() + 1
            val places = DoubleArray(2 * count)
            val distances = DoubleArray(count)
            var at = 0
            var start = 0.0
            legs.forEachIndexed { leg, (distance, bearing) ->
                for (i in 0 until steps[leg]) {
                    val way = distance * i / steps[leg]
                    if (i == 0) points.copyInto(places, 2 * at, 2 * leg, 2 * leg + 2)
                    else Geodesic.destination(points[2 * leg], points[2 * leg + 1], bearing, way, places, at)
                    distances[at++] = start + way
                }
                start += distance
            }
            points.copyInto(places, 2 * at, points.size - 2)
            distances[at] = start
            return places to distances
        }
    }
}
