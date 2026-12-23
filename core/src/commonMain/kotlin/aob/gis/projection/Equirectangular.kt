package aob.gis.projection

import aob.gis.geometry.Bounds
import kotlin.math.PI
import kotlin.math.abs

/**
 * The geographic projection: longitude and latitude as plain x and y, also called equirectangular or
 * plate carrée. Its EPSG number is 4326. Much map data is stored this way, and it
 * covers both poles. One degree is the same number of metres in both directions, everywhere.
 */
public object Equirectangular : Projection {
    /** Projected metres for each degree of longitude or latitude. */
    public const val METRES_PER_DEGREE: Double = Wgs84.A * DEGREES_TO_RADIANS

    override val name: String get() = "Geographic"
    override val bounds: Bounds =
        Bounds(-PI * Wgs84.A, -PI * Wgs84.A / 2, PI * Wgs84.A, PI * Wgs84.A / 2)
    override val wrapsAround: Boolean get() = true

    override fun forward(
        source: DoubleArray,
        sourceOffset: Int,
        target: DoubleArray,
        targetOffset: Int,
        count: Int,
    ) {
        for (i in 0 until count) {
            val longitude = source[2 * (sourceOffset + i)]
            val latitude = source[2 * (sourceOffset + i) + 1]
            val at = 2 * (targetOffset + i)
            val visible = abs(latitude) <= 90.0
            target[at] = if (visible) longitude * METRES_PER_DEGREE else Double.NaN
            target[at + 1] = if (visible) latitude * METRES_PER_DEGREE else Double.NaN
        }
    }

    override fun inverse(
        source: DoubleArray,
        sourceOffset: Int,
        target: DoubleArray,
        targetOffset: Int,
        count: Int,
    ) {
        for (i in 0 until count) {
            val x = source[2 * (sourceOffset + i)]
            val y = source[2 * (sourceOffset + i) + 1]
            val at = 2 * (targetOffset + i)
            target[at] = x / METRES_PER_DEGREE
            target[at + 1] = y / METRES_PER_DEGREE
        }
    }
}
