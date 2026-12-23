package aob.gis.projection

import aob.gis.geometry.Bounds
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.asin
import kotlin.math.atanh
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.withSign

/**
 * Lambert's cylindrical equal-area projection. Every area on the map has its true size compared with
 * the others, so it suits density and coverage maps. In return, shapes are flattened towards the poles.
 *
 * @param standardParallel the latitude, north and south, where shapes are true, in degrees from 0 to 55.
 *   Lambert's own version has 0. A higher one makes the map narrower and taller, with the same areas.
 */
public class LambertCylindrical(public val standardParallel: Double = 0.0) : Projection {
    init {
        // Above 55.6 degrees the map would be taller than wide, which the map's grid has no room for.
        require(standardParallel in 0.0..55.0) { "The standard parallel must be from 0 to 55 degrees" }
    }

    /** Projected metres for one degree of longitude. */
    private val xScale: Double

    /** Projected metres for one unit of [authalic]. */
    private val yScale: Double

    init {
        val sine = sin(standardParallel * DEGREES_TO_RADIANS)
        val k = cos(standardParallel * DEGREES_TO_RADIANS) / sqrt(1.0 - Wgs84.E2 * sine * sine)
        xScale = Wgs84.A * k * DEGREES_TO_RADIANS
        yScale = Wgs84.A * (1.0 - Wgs84.E2) / (2.0 * k)
    }

    override val name: String =
        if (standardParallel == 0.0) "Lambert cylindrical" else "Lambert cylindrical $standardParallel°"
    override val bounds: Bounds =
        Bounds(-180.0 * xScale, -yScale * AT_POLE, 180.0 * xScale, yScale * AT_POLE)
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
            if (abs(latitude) <= 90.0) {
                target[at] = longitude * xScale
                target[at + 1] = yScale * authalic(sin(latitude * DEGREES_TO_RADIANS))
            } else {
                target[at] = Double.NaN
                target[at + 1] = Double.NaN
            }
        }
    }

    /** A place above or below the map gets a latitude beyond 90 degrees, as in [Equirectangular]. */
    override fun inverse(
        source: DoubleArray,
        sourceOffset: Int,
        target: DoubleArray,
        targetOffset: Int,
        count: Int,
    ) {
        for (i in 0 until count) {
            val x = source[2 * (sourceOffset + i)]
            val q = source[2 * (sourceOffset + i) + 1] / yScale
            val at = 2 * (targetOffset + i)
            target[at] = x / xScale
            val beyond = abs(q) - AT_POLE
            target[at + 1] = if (beyond > ROUNDING) {
                (90.0 + beyond * RADIANS_TO_DEGREES).withSign(q)
            } else {
                asin(sineOfLatitude(q).coerceIn(-1.0, 1.0)) * RADIANS_TO_DEGREES
            }
        }
    }

    private companion object {
        /** [authalic] at the north pole. */
        val AT_POLE = authalic(1.0)
        const val ROUNDING = 1e-12

        /** Grows with the area between the equator and a latitude, given its sine. */
        fun authalic(sine: Double): Double =
            sine / (1.0 - Wgs84.E2 * sine * sine) + atanh(Wgs84.E * sine) / Wgs84.E

        /** Inverse of [authalic], by Newton's method. It is almost a straight line, also at the poles. */
        fun sineOfLatitude(q: Double): Double {
            var sine = q / AT_POLE
            // Three rounds reach full precision anywhere on the earth.
            repeat(3) {
                val w = 1.0 - Wgs84.E2 * sine * sine
                sine += (q - authalic(sine)) * w * w / 2.0
            }
            return sine
        }
    }
}
