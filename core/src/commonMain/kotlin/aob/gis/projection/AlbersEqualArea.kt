package aob.gis.projection

import aob.gis.geometry.Bounds
import kotlin.math.abs
import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.round
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Albers' equal-area conic projection, for countries that are wide from west to east. Every area has
 * its true size compared with the others.
 *
 * @param centralMeridian the longitude that runs straight up.
 * @param originLatitude the latitude where y is [falseNorthing] on the central meridian.
 * @param firstParallel a latitude where the map is true to scale.
 * @param secondParallel the other one.
 * @param ellipsoid the shape of the earth that longitudes and latitudes refer to.
 */
public class AlbersEqualArea(
    public val centralMeridian: Double,
    originLatitude: Double,
    public val firstParallel: Double,
    public val secondParallel: Double,
    private val falseEasting: Double = 0.0,
    private val falseNorthing: Double = 0.0,
    override val name: String = "Albers equal area",
    private val ellipsoid: Ellipsoid = Ellipsoid.WGS84,
) : Projection {
    /** How many degrees the map turns for one degree of longitude. It is negative in the south. */
    private val cone: Double
    private val constant: Double
    private val originRadius: Double

    init {
        require(abs(firstParallel) < 90.0 && abs(secondParallel) < 90.0 && abs(firstParallel + secondParallel) >= 1.0) {
            "No cone fits the standard parallels $firstParallel and $secondParallel"
        }
        val radius1 = ellipsoid.parallelRadius(firstParallel)
        val radius2 = ellipsoid.parallelRadius(secondParallel)
        cone = if (abs(firstParallel - secondParallel) < 1e-6) {
            sin(firstParallel * DEGREES_TO_RADIANS)
        } else {
            (radius1 * radius1 - radius2 * radius2) / (areaTo(secondParallel) - areaTo(firstParallel))
        }
        constant = radius1 * radius1 + cone * areaTo(firstParallel)
        originRadius = radius(originLatitude)
    }

    override val area: Bounds =
        Bounds(centralMeridian - MAX_LONGITUDE_DIFFERENCE, -90.0, centralMeridian + MAX_LONGITUDE_DIFFERENCE, 90.0)
    override val bounds: Bounds = boundsOf(area)

    private fun areaTo(latitude: Double): Double =
        (1.0 - ellipsoid.e2) * ellipsoid.authalic(sin(latitude * DEGREES_TO_RADIANS))

    /** Metres from the tip of the cone, with the sign of [cone]. */
    private fun radius(latitude: Double): Double =
        ellipsoid.semiMajorAxis * sqrt(maxOf(constant - cone * areaTo(latitude), 0.0)) / cone

    override fun forward(source: DoubleArray, sourceOffset: Int, target: DoubleArray, targetOffset: Int, count: Int) {
        for (i in 0 until count) {
            var difference = source[2 * (sourceOffset + i)] - centralMeridian
            difference -= 360.0 * round(difference / 360.0)
            val latitude = source[2 * (sourceOffset + i) + 1]
            val at = 2 * (targetOffset + i)
            if (abs(difference) <= MAX_LONGITUDE_DIFFERENCE && abs(latitude) <= 90.0) {
                val radius = radius(latitude)
                val turn = cone * difference * DEGREES_TO_RADIANS
                target[at] = falseEasting + radius * sin(turn)
                target[at + 1] = falseNorthing + originRadius - radius * cos(turn)
            } else {
                target[at] = Double.NaN
                target[at + 1] = Double.NaN
            }
        }
    }

    /** Beside the fan there is no place, and the result is `NaN, NaN`. */
    override fun inverse(source: DoubleArray, sourceOffset: Int, target: DoubleArray, targetOffset: Int, count: Int) {
        val sign = if (cone > 0.0) 1.0 else -1.0
        for (i in 0 until count) {
            val x = sign * (source[2 * (sourceOffset + i)] - falseEasting)
            val down = sign * (originRadius - (source[2 * (sourceOffset + i) + 1] - falseNorthing))
            val at = 2 * (targetOffset + i)
            val radius = hypot(x, down) * cone / ellipsoid.semiMajorAxis
            val q = (constant - radius * radius) / cone / (1.0 - ellipsoid.e2)
            val difference = atan2(x, down) * RADIANS_TO_DEGREES / cone
            if (abs(difference) <= 180.0 && abs(q) <= ellipsoid.authalicPole * (1.0 + 1e-12)) {
                target[at] = normalizeLongitude(centralMeridian + difference)
                target[at + 1] = asin(ellipsoid.sineOfLatitude(q).coerceIn(-1.0, 1.0)) * RADIANS_TO_DEGREES
            } else {
                target[at] = Double.NaN
                target[at + 1] = Double.NaN
            }
        }
    }

    public companion object {
        /** Leaves a gap in the fan, on the other side of the earth. */
        public const val MAX_LONGITUDE_DIFFERENCE: Double = 150.0
    }
}
