package aob.gis.projection

import aob.gis.geometry.Bounds
import aob.gis.math.fastTan
import kotlin.math.abs
import kotlin.math.asinh
import kotlin.math.atan
import kotlin.math.PI
import kotlin.math.sinh

/** Web Mercator (EPSG:3857), the projection of most web map tiles. It cannot show the poles. */
public object WebMercator : Projection {
    /** The highest latitude on the usual square world map. */
    public const val MAX_LATITUDE: Double = 85.0511287798066

    private const val HALF_WORLD = PI * Wgs84.A

    override val name: String get() = "Web Mercator"
    override val bounds: Bounds = Bounds(-HALF_WORLD, -HALF_WORLD, HALF_WORLD, HALF_WORLD)
    override val area: Bounds = Bounds(-180.0, -MAX_LATITUDE, 180.0, MAX_LATITUDE)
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
            if (abs(latitude) <= MAX_LATITUDE) {
                target[at] = Wgs84.A * DEGREES_TO_RADIANS * longitude
                target[at + 1] = Wgs84.A * asinh(fastTan(latitude * DEGREES_TO_RADIANS))
            } else {
                target[at] = Double.NaN
                target[at + 1] = Double.NaN
            }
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
            target[at] = x / Wgs84.A * RADIANS_TO_DEGREES
            target[at + 1] = atan(sinh(y / Wgs84.A)) * RADIANS_TO_DEGREES
        }
    }
}
