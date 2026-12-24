package aob.gis.map

import aob.gis.projection.Projection
import kotlin.math.abs
import kotlin.math.hypot

/**
 * Splits edges where the projection bends them, and leaves out what it cannot show.
 *
 * @param shortEdgeDegrees edges up to this length are never split.
 * @param maxErrorMetres how far the middle of an edge may be from its true place.
 * @param longEdgeDegrees edges longer than this are always split.
 */
internal abstract class EdgeSplitter(
    private val projection: Projection,
    private val shortEdgeDegrees: Double,
    private val maxErrorMetres: Double,
    private val longEdgeDegrees: Double = LONG_EDGE_DEGREES,
) {
    private val middle = DoubleArray(2)

    /** Gets each piece in projected metres. */
    protected abstract fun add(x0: Double, y0: Double, x1: Double, y1: Double)

    /** True to leave an edge out. */
    protected open fun isCut(lon0: Double, lat0: Double, lon1: Double, lat1: Double): Boolean = false

    /** Adds an edge, given in degrees and in projected metres. It takes the short way around the world. */
    fun addEdge(
        lon0: Double, lat0: Double, x0: Double, y0: Double,
        lon1: Double, lat1: Double, x1: Double, y1: Double,
    ) {
        if (abs(lon1 - lon0) <= 180.0) return addDirectEdge(lon0, lat0, x0, y0, lon1, lat1, x1, y1)
        // From 179 to -179 is a short step across longitude 180, not a trip around the world.
        val near = if (lon1 < lon0) lon1 + 360.0 else lon1 - 360.0
        middle[0] = near
        middle[1] = lat1
        projection.forward(middle, 0, middle, 0, 1)
        addDirectEdge(lon0, lat0, x0, y0, near, lat1, middle[0], middle[1])
    }

    /** The same for an edge that may be longer than half the world. */
    fun addDirectEdge(
        lon0: Double, lat0: Double, x0: Double, y0: Double,
        lon1: Double, lat1: Double, x1: Double, y1: Double,
    ) {
        if (!isCut(lon0, lat0, lon1, lat1)) split(lon0, lat0, x0, y0, lon1, lat1, x1, y1, 0)
    }

    private fun split(
        lon0: Double, lat0: Double, x0: Double, y0: Double,
        lon1: Double, lat1: Double, x1: Double, y1: Double,
        depth: Int,
    ) {
        val visible0 = !x0.isNaN()
        val visible1 = !x1.isNaN()
        val length = maxOf(abs(lon1 - lon0), abs(lat1 - lat0))
        if (length > shortEdgeDegrees && depth < MAX_DEPTH) {
            val lon = (lon0 + lon1) / 2
            val lat = (lat0 + lat1) / 2
            middle[0] = lon
            middle[1] = lat
            projection.forward(middle, 0, middle, 0, 1)
            val x = middle[0]
            val y = middle[1]
            // A long S-shaped edge can pass through its own middle, so long edges always split.
            val bends = length > longEdgeDegrees || visible0 != visible1 ||
                hypot(x - (x0 + x1) / 2, y - (y0 + y1) / 2) > maxErrorMetres
            if (bends) {
                split(lon0, lat0, x0, y0, lon, lat, x, y, depth + 1)
                split(lon, lat, x, y, lon1, lat1, x1, y1, depth + 1)
                return
            }
        }
        if (visible0 && visible1) add(x0, y0, x1, y1)
    }

    companion object {
        const val LONG_EDGE_DEGREES = 5.0
        private const val MAX_DEPTH = 12
    }
}
