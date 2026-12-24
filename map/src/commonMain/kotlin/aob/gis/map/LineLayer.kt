package aob.gis.map

import aob.gis.geometry.GeometryBatch
import aob.gis.geometry.PartType
import aob.gis.projection.Projection
import kotlin.math.abs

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
) : MapLayer() {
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

/** Collects the segments of map data. */
private class SegmentBuilder(projection: Projection, private val grid: WorldGrid, expected: Int) :
    EdgeSplitter(
        projection, shortEdgeDegrees = 0.1, maxErrorMetres = 20.0,
        // On the globe, a straight piece of this length is less than 20 metres off.
        longEdgeDegrees = if (grid.isGlobe) 0.25 else LONG_EDGE_DEGREES,
    ) {
    var segments = IntArray(maxOf(expected, 16) * 4)
        private set
    var count = 0
        private set

    override fun add(x0: Double, y0: Double, x1: Double, y1: Double) {
        if (count * 4 == segments.size) segments = segments.copyOf(segments.size * 2)
        val at = count++ * 4
        segments[at] = WorldGrid.wrap(grid.toUnitsX(x0))
        segments[at + 1] = WorldGrid.wrap(grid.toUnitsY(y0))
        segments[at + 2] = WorldGrid.wrap(grid.toUnitsX(x1))
        segments[at + 3] = WorldGrid.wrap(grid.toUnitsY(y1))
    }

    /** True for an edge that exists only because map data is cut at longitude 180 or at a pole. */
    override fun isCut(lon0: Double, lat0: Double, lon1: Double, lat1: Double): Boolean =
        (lon0 == lon1 && abs(lon0) == 180.0) || (lat0 == lat1 && abs(lat0) == 90.0)
}
