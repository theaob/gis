package aob.gis.map

import aob.gis.geometry.GeometryBatch
import aob.gis.geometry.PartType
import aob.gis.projection.Projection
import kotlin.math.abs
import kotlin.math.hypot

/**
 * The lines and polygon outlines of a [GeometryBatch] in longitude and latitude. Points are not
 * drawn.
 *
 * @param rgb colour as `0xRRGGBB`.
 * @param widthPixels thickness on screen, whatever the zoom.
 */
public class LineLayer(
    private val geometry: GeometryBatch,
    public val rgb: Int,
    public val widthPixels: Float,
) {
    /** `x, y` of both ends of each segment, in grid units. */
    internal var segments = IntArray(0)
        private set
    internal var segmentCount = 0
        private set

    /** Goes up each time [segments] changes, so that a renderer knows when to upload it. */
    internal var version = 0
        private set

    internal fun changeProjection(projection: Projection, grid: WorldGrid) {
        val projected = DoubleArray(geometry.pointCount * 2)
        projection.forward(geometry.coordinates, 0, projected, 0, geometry.pointCount)
        val builder = SegmentBuilder(projection, grid, geometry.pointCount)
        for (part in geometry.partEnds.indices) {
            if (geometry.partType(part) == PartType.POINT) continue
            for (ring in geometry.ringStart(part) until geometry.ringEnd(part)) {
                for (i in geometry.pointStart(ring) + 1 until geometry.pointEnd(ring)) {
                    builder.addEdge(
                        geometry.x(i - 1), geometry.y(i - 1), projected[2 * i - 2], projected[2 * i - 1],
                        geometry.x(i), geometry.y(i), projected[2 * i], projected[2 * i + 1],
                    )
                }
            }
        }
        segments = builder.segments
        segmentCount = builder.count
        version++
    }
}

/** Collects segments, splitting an edge where the projection bends it or where the map ends. */
private class SegmentBuilder(private val projection: Projection, private val grid: WorldGrid, expected: Int) {
    var segments = IntArray(maxOf(expected, 16) * 4)
        private set
    var count = 0
        private set
    private val middle = DoubleArray(2)

    /** Adds an edge, given in degrees and in projected metres. */
    fun addEdge(
        lon0: Double, lat0: Double, x0: Double, y0: Double,
        lon1: Double, lat1: Double, x1: Double, y1: Double,
    ) {
        if (abs(lon1 - lon0) <= 180.0) return split(lon0, lat0, x0, y0, lon1, lat1, x1, y1, 0)
        // From 179 to -179 is a short step across longitude 180, not a trip around the world.
        val near = if (lon1 < lon0) lon1 + 360.0 else lon1 - 360.0
        middle[0] = near
        middle[1] = lat1
        projection.forward(middle, 0, middle, 0, 1)
        split(lon0, lat0, x0, y0, near, lat1, middle[0], middle[1], 0)
    }

    private fun split(
        lon0: Double, lat0: Double, x0: Double, y0: Double,
        lon1: Double, lat1: Double, x1: Double, y1: Double,
        depth: Int,
    ) {
        if (isCut(lon0, lat0, lon1, lat1)) return
        val visible0 = !x0.isNaN()
        val visible1 = !x1.isNaN()
        val length = maxOf(abs(lon1 - lon0), abs(lat1 - lat0))
        if (length > SHORT_EDGE_DEGREES && depth < MAX_DEPTH) {
            val lon = (lon0 + lon1) / 2
            val lat = (lat0 + lat1) / 2
            middle[0] = lon
            middle[1] = lat
            projection.forward(middle, 0, middle, 0, 1)
            val x = middle[0]
            val y = middle[1]
            // A long S-shaped edge can pass through its own middle, so long edges always split.
            val bends = length > LONG_EDGE_DEGREES || visible0 != visible1 ||
                hypot(x - (x0 + x1) / 2, y - (y0 + y1) / 2) > MAX_ERROR_METRES
            if (bends) {
                split(lon0, lat0, x0, y0, lon, lat, x, y, depth + 1)
                split(lon, lat, x, y, lon1, lat1, x1, y1, depth + 1)
                return
            }
        }
        if (visible0 && visible1) add(x0, y0, x1, y1)
    }

    private fun add(x0: Double, y0: Double, x1: Double, y1: Double) {
        if (count * 4 == segments.size) segments = segments.copyOf(segments.size * 2)
        val at = count++ * 4
        segments[at] = WorldGrid.wrap(grid.toUnitsX(x0))
        segments[at + 1] = WorldGrid.wrap(grid.toUnitsY(y0))
        segments[at + 2] = WorldGrid.wrap(grid.toUnitsX(x1))
        segments[at + 3] = WorldGrid.wrap(grid.toUnitsY(y1))
    }

    /** True for an edge that exists only because map data is cut at longitude 180 or at a pole. */
    private fun isCut(lon0: Double, lat0: Double, lon1: Double, lat1: Double): Boolean =
        (lon0 == lon1 && abs(lon0) == 180.0) || (lat0 == lat1 && abs(lat0) == 90.0)

    private companion object {
        const val SHORT_EDGE_DEGREES = 0.1
        const val LONG_EDGE_DEGREES = 5.0
        const val MAX_ERROR_METRES = 20.0
        const val MAX_DEPTH = 12
    }
}
