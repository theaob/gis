package aob.gis.geometry

/** Kind of a geometry. [code] is the type number used by WKB. */
public enum class GeometryType(public val code: Int) {
    /** A feature without a geometry. */
    NONE(0),
    POINT(1),
    LINE_STRING(2),
    POLYGON(3),
    MULTI_POINT(4),
    MULTI_LINE_STRING(5),
    MULTI_POLYGON(6),
    GEOMETRY_COLLECTION(7),
}

/** Kind of one part of a geometry. */
public enum class PartType { POINT, LINE_STRING, POLYGON }

/**
 * Many geometries stored in a few flat arrays.
 *
 * Every geometry has the same three levels: a geometry is a range of parts, a part is a range of
 * rings, and a ring is a range of points. A point or a line string is a part with one ring. The
 * range of element `i` runs from `ends[i - 1]` (0 for the first) to `ends[i]`.
 *
 * Coordinates are `x, y` pairs. Geographic data uses longitude and latitude in degrees.
 *
 * Members of a geometry collection are stored as its parts, so a multi-geometry inside a
 * collection becomes several simple members.
 *
 * The arrays are exposed without copying, for speed. Treat them as read-only.
 */
public class GeometryBatch internal constructor(
    /** `x, y` of every point. */
    public val coordinates: DoubleArray,
    /** Height of every point, `NaN` where missing, or null if no point has one. */
    public val heights: DoubleArray?,
    /** End of each ring, counted in points. */
    public val ringEnds: IntArray,
    /** End of each part, counted in rings. */
    public val partEnds: IntArray,
    /** End of each geometry, counted in parts. */
    public val geometryEnds: IntArray,
    private val partTypes: ByteArray,
    private val types: ByteArray,
) {
    /** Number of geometries. */
    public val size: Int get() = types.size
    public val pointCount: Int get() = coordinates.size / 2

    public fun type(geometry: Int): GeometryType = GEOMETRY_TYPES[types[geometry].toInt()]
    public fun partType(part: Int): PartType = PART_TYPES[partTypes[part].toInt()]

    public fun partStart(geometry: Int): Int = start(geometryEnds, geometry)
    public fun partEnd(geometry: Int): Int = geometryEnds[geometry]
    public fun ringStart(part: Int): Int = start(partEnds, part)
    public fun ringEnd(part: Int): Int = partEnds[part]
    public fun pointStart(ring: Int): Int = start(ringEnds, ring)
    public fun pointEnd(ring: Int): Int = ringEnds[ring]

    public fun x(point: Int): Double = coordinates[2 * point]
    public fun y(point: Int): Double = coordinates[2 * point + 1]

    /** The points of one geometry. Its points are stored next to each other. */
    public fun points(geometry: Int): IntRange {
        val from = start(ringEnds, start(partEnds, partStart(geometry)))
        val to = start(ringEnds, start(partEnds, partEnd(geometry)))
        return from until to
    }

    /** True if at least one point of [geometry] has a height. */
    public fun hasHeights(geometry: Int): Boolean {
        val heights = heights ?: return false
        for (point in points(geometry)) if (!heights[point].isNaN()) return true
        return false
    }

    /** Bounds of one geometry, or [Bounds.EMPTY] if it has no points. */
    public fun bounds(geometry: Int): Bounds {
        val points = points(geometry)
        if (points.isEmpty()) return Bounds.EMPTY
        var minX = Double.POSITIVE_INFINITY
        var minY = Double.POSITIVE_INFINITY
        var maxX = Double.NEGATIVE_INFINITY
        var maxY = Double.NEGATIVE_INFINITY
        for (point in points) {
            val x = x(point)
            val y = y(point)
            if (x < minX) minX = x
            if (x > maxX) maxX = x
            if (y < minY) minY = y
            if (y > maxY) maxY = y
        }
        return Bounds(minX, minY, maxX, maxY)
    }

    private companion object {
        val GEOMETRY_TYPES = GeometryType.entries.toTypedArray()
        val PART_TYPES = PartType.entries.toTypedArray()

        fun start(ends: IntArray, index: Int): Int = if (index == 0) 0 else ends[index - 1]
    }
}
