package aob.gis.projection

import aob.gis.geometry.Bounds
import kotlin.math.abs
import kotlin.math.atan
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tan

/**
 * Ellipsoidal polar stereographic projection on WGS 84. It shows one hemisphere, with the pole in
 * the middle.
 *
 * @param centralMeridian the longitude that runs straight down from the north pole, or straight up
 *   from the south pole.
 */
public class PolarStereographic private constructor(
    override val name: String,
    /** True for a map around the north pole, false for one around the south pole. */
    public val isNorth: Boolean,
    public val centralMeridian: Double,
    private val falseEasting: Double,
    private val falseNorthing: Double,
    /** Distance from the pole, divided by the tangent of half the conformal colatitude. */
    private val radiusFactor: Double,
) : Projection {

    // On the equator the tangent is 1, so the factor is also the radius of the hemisphere.
    override val bounds: Bounds = Bounds(
        falseEasting - radiusFactor,
        falseNorthing - radiusFactor,
        falseEasting + radiusFactor,
        falseNorthing + radiusFactor,
    )

    override val area: Bounds = if (isNorth) Bounds(-180.0, 0.0, 180.0, 90.0) else Bounds(-180.0, -90.0, 180.0, 0.0)

    override fun forward(
        source: DoubleArray,
        sourceOffset: Int,
        target: DoubleArray,
        targetOffset: Int,
        count: Int,
    ) {
        val sign = if (isNorth) 1.0 else -1.0
        for (i in 0 until count) {
            val latitude = sign * source[2 * (sourceOffset + i) + 1]
            val lambda = (source[2 * (sourceOffset + i)] - centralMeridian) * DEGREES_TO_RADIANS
            val at = 2 * (targetOffset + i)
            if (latitude in 0.0..90.0) {
                val radius = radiusFactor * halfColatitudeTangent(latitude)
                target[at] = falseEasting + radius * sin(lambda)
                target[at + 1] = falseNorthing - sign * radius * cos(lambda)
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
        val sign = if (isNorth) 1.0 else -1.0
        for (i in 0 until count) {
            val x = source[2 * (sourceOffset + i)] - falseEasting
            val y = -sign * (source[2 * (sourceOffset + i) + 1] - falseNorthing)
            val at = 2 * (targetOffset + i)
            val t = hypot(x, y) / radiusFactor
            val latitude = if (t == 0.0) {
                90.0
            } else {
                atan(Wgs84.geographicTangent((1.0 / t - t) / 2.0)) * RADIANS_TO_DEGREES
            }
            target[at] = normalizeLongitude(centralMeridian + atan2(x, y) * RADIANS_TO_DEGREES)
            target[at + 1] = sign * latitude
        }
    }

    public companion object {
        /** The variant that is true to scale along [standardParallel], such as EPSG:3413. */
        public fun withStandardParallel(
            name: String,
            standardParallel: Double,
            centralMeridian: Double,
        ): PolarStereographic {
            val latitude = abs(standardParallel)
            require(latitude > 0.0 && latitude < 90.0) {
                "The standard parallel must lie between the equator and a pole, but was $standardParallel"
            }
            val sin = sin(latitude * DEGREES_TO_RADIANS)
            val cos = cos(latitude * DEGREES_TO_RADIANS)
            val parallelRadius = Wgs84.A * cos / sqrt(1.0 - Wgs84.E2 * sin * sin)
            return PolarStereographic(
                name, standardParallel > 0.0, centralMeridian, 0.0, 0.0,
                parallelRadius / halfColatitudeTangent(latitude),
            )
        }

        /** Universal Polar Stereographic, the partner of UTM near the poles. */
        public fun ups(north: Boolean): PolarStereographic {
            val e = Wgs84.E
            val factor = 2.0 * Wgs84.A * 0.994 / sqrt((1.0 + e).pow(1.0 + e) * (1.0 - e).pow(1.0 - e))
            return PolarStereographic(
                "UPS ${if (north) "North" else "South"}", north, 0.0, 2_000_000.0, 2_000_000.0, factor,
            )
        }

        /** WGS 84 / NSIDC Sea Ice Polar Stereographic North (EPSG:3413). */
        public val ARCTIC: PolarStereographic =
            withStandardParallel("Arctic Polar Stereographic", 70.0, -45.0)

        /** WGS 84 / Antarctic Polar Stereographic (EPSG:3031). */
        public val ANTARCTIC: PolarStereographic =
            withStandardParallel("Antarctic Polar Stereographic", -71.0, 0.0)

        /** Tangent of half the angle between the pole and the conformal latitude. */
        private fun halfColatitudeTangent(latitude: Double): Double {
            if (latitude == 90.0) return 0.0
            val tau = Wgs84.conformalTangent(tan(latitude * DEGREES_TO_RADIANS))
            return 1.0 / (tau + sqrt(1.0 + tau * tau))
        }
    }
}
