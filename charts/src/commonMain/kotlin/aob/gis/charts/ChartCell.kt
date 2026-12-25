package aob.gis.charts

import aob.gis.geometry.Bounds
import aob.gis.text.toNumberOrNull

/** What the place of a [ChartFeature] is made of. */
public enum class ChartGeometry { NONE, POINT, SOUNDINGS, LINE, AREA }

/**
 * A chart file: one cell of a nautical chart, with its updates.
 *
 * @property name of the file, such as `US5NY1CM`.
 * @property edition number of the edition, and [update] that of the last update in it.
 * @property issued date of the last change, as `20261224`.
 * @property scale the chart is made for 1 : [scale], or 0 if the file doesn't tell.
 * @property bounds longitudes and latitudes of all that is in it.
 * @property skipped number of features that were left out, because something they refer to is missing.
 */
public class ChartCell internal constructor(
    public val name: String,
    public val edition: String,
    public val update: Int,
    public val issued: String,
    public val scale: Int,
    public val features: List<ChartFeature>,
    public val skipped: Int,
    /** All lines between two nodes. Areas next to each other share them. */
    internal val edges: List<DoubleArray>,
) {
    public val bounds: Bounds = features.map { it.bounds }.filterNot { it.isEmpty }.reduceOrNull { a, b ->
        Bounds(minOf(a.minX, b.minX), minOf(a.minY, b.minY), maxOf(a.maxX, b.maxX), maxOf(a.maxY, b.maxY))
    } ?: Bounds.EMPTY

    /** The areas that have data, or an empty list if the file doesn't tell. */
    internal val coverage: List<ChartFeature> = features.filter { it.type == "M_COVR" && it["CATCOV"] == "1" && it.geometry == ChartGeometry.AREA }

    /** True if the cell has data at a place. */
    public fun covers(longitude: Double, latitude: Double): Boolean =
        if (coverage.isEmpty()) bounds.contains(longitude, latitude) else coverage.any { it.contains(longitude, latitude) }

    public companion object {
        /** Reads a chart in the format S-57 or S-101, whichever it is. See [S57.read]. */
        public fun read(base: ByteArray, updates: List<ByteArray> = emptyList()): ChartCell =
            if (S101.isFormatOf(base)) S101.read(base, updates) else S57.read(base, updates)
    }
}

/**
 * A thing on a chart, such as a buoy, or an area of one depth range.
 *
 * @property type its short name in S-57, such as `BOYLAT`, or the name in S-101 of what S-57 doesn't have. [ChartNames] has names for people.
 * @property attributes values by the short name of the attribute, such as `COLOUR` to `3,1`.
 * @property points `longitude, latitude` of the point or the soundings. Empty for lines and areas.
 * @property depths metres of each sounding.
 * @property lines what to draw of a line, or of the outline of an area. Parts at the edge of the cell are left out.
 * @property rings the outline of an area, then its holes.
 */
public class ChartFeature internal constructor(
    public val type: String,
    public val attributes: Map<String, String>,
    public val geometry: ChartGeometry,
    public val points: DoubleArray = NOTHING,
    public val depths: DoubleArray = NOTHING,
    public val lines: List<DoubleArray> = emptyList(),
    public val rings: List<DoubleArray> = emptyList(),
    /** Numbers of its edges in the cell. */
    internal val edges: IntArray = IntArray(0),
) {
    public val bounds: Bounds = boundsOf(if (rings.isEmpty()) lines + points else rings)

    /** Something else at the same place. */
    internal fun with(type: String, attributes: Map<String, String>) = ChartFeature(type, attributes, geometry, points, depths, lines, rings, edges)

    public operator fun get(attribute: String): String? = attributes[attribute]?.takeIf { it.isNotEmpty() }

    /** An attribute as a number, or null if it is not known. */
    public fun number(attribute: String): Double? = this[attribute]?.toNumberOrNull()

    /** The numbers of a list, such as the colours from top to bottom. */
    internal fun list(attribute: String): List<Int> = this[attribute]?.split(',')?.mapNotNull { it.trim().toIntOrNull() }.orEmpty()

    /** True if a place is inside this area. */
    public fun contains(longitude: Double, latitude: Double): Boolean =
        bounds.contains(longitude, latitude) && rings.count { isInside(it, longitude, latitude) } % 2 == 1

    /** A place on it for a symbol or a text: inside an area where it is wide, or in the middle of a line. */
    internal val middle: DoubleArray by lazy(LazyThreadSafetyMode.NONE) {
        when (geometry) {
            ChartGeometry.AREA -> widestPlace()
            ChartGeometry.LINE -> (lines.maxByOrNull { it.size } ?: DoubleArray(2)).let { line ->
                val half = (line.size / 2 - 1) / 2 * 2
                if (line.size < 4) line else DoubleArray(2) { (line[half + it] + line[half + 2 + it]) / 2 }
            }
            else -> points
        }
    }

    private fun widestPlace(): DoubleArray {
        val best = doubleArrayOf((bounds.minX + bounds.maxX) / 2, (bounds.minY + bounds.maxY) / 2)
        var most = 0.0
        for (eighth in intArrayOf(4, 3, 5, 2, 6)) {
            val y = bounds.minY + bounds.height * (eighth + 0.013) / 8
            val crossings = ArrayList<Double>()
            for (ring in rings) for (i in ring.indices step 2) {
                val j = if (i == 0) ring.size - 2 else i - 2
                if ((ring[i + 1] > y) != (ring[j + 1] > y)) crossings += ring[j] + (ring[i] - ring[j]) * (y - ring[j + 1]) / (ring[i + 1] - ring[j + 1])
            }
            crossings.sort()
            // A place nearer to the middle wins if it is almost as wide.
            for (i in 0 until crossings.size - 1 step 2) if (crossings[i + 1] - crossings[i] > most * 1.2) {
                most = crossings[i + 1] - crossings[i]
                best[0] = (crossings[i] + crossings[i + 1]) / 2
                best[1] = y
            }
        }
        return best
    }

    internal companion object {
        val NOTHING = DoubleArray(0)

        fun isInside(ring: DoubleArray, x: Double, y: Double): Boolean {
            var isInside = false
            var j = ring.size - 2
            for (i in ring.indices step 2) {
                if ((ring[i + 1] > y) != (ring[j + 1] > y) &&
                    x < ring[j] + (ring[i] - ring[j]) * (y - ring[j + 1]) / (ring[i + 1] - ring[j + 1])
                ) isInside = !isInside
                j = i
            }
            return isInside
        }
    }
}

private fun boundsOf(parts: List<DoubleArray>): Bounds {
    var minX = Double.POSITIVE_INFINITY
    var minY = Double.POSITIVE_INFINITY
    var maxX = Double.NEGATIVE_INFINITY
    var maxY = Double.NEGATIVE_INFINITY
    for (part in parts) for (i in part.indices step 2) {
        minX = minOf(minX, part[i])
        maxX = maxOf(maxX, part[i])
        minY = minOf(minY, part[i + 1])
        maxY = maxOf(maxY, part[i + 1])
    }
    return if (minX > maxX) Bounds.EMPTY else Bounds(minX, minY, maxX, maxY)
}
