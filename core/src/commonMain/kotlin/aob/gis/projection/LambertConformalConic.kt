package aob.gis.projection

import aob.gis.geometry.Bounds
import aob.gis.math.fastCos
import aob.gis.math.fastSin
import kotlin.math.abs
import kotlin.math.atan
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.ln
import kotlin.math.PI
import kotlin.math.pow
import kotlin.math.round
import kotlin.math.sin

/**
 * Lambert's conformal conic projection, the usual one for aeronautical charts and for
 * countries that are wide from west to east. Shapes and angles are true, and a straight line is
 * close to the shortest way.
 *
 * The map is a fan around the pole that is nearer to the standard parallels. It shows
 * [MAX_LONGITUDE_DIFFERENCE] degrees to both sides of the central meridian, and reaches
 * [BEYOND_EQUATOR] degrees across the equator.
 *
 * @param centralMeridian the longitude that runs straight up.
 * @param originLatitude the latitude where y is [falseNorthing] on the central meridian.
 * @param firstParallel a latitude where the map is true to scale.
 * @param secondParallel the other one, or the same again for a cone that only touches the earth.
 * @param scale the scale at the standard parallels, which national grids with only one of them often make smaller than 1.
 * @param ellipsoid the shape of the earth that longitudes and latitudes refer to.
 */
public class LambertConformalConic(
    public val centralMeridian: Double,
    originLatitude: Double,
    public val firstParallel: Double,
    public val secondParallel: Double = firstParallel,
    private val falseEasting: Double = 0.0,
    private val falseNorthing: Double = 0.0,
    override val name: String = "Lambert conformal conic",
    scale: Double = 1.0,
    private val ellipsoid: Ellipsoid = Ellipsoid.WGS84,
) : Projection {
    /** True if the fan has the north pole at its tip, false for the south pole. */
    public val isNorth: Boolean = firstParallel + secondParallel > 0.0

    /** How many degrees the map turns for one degree of longitude, from 0 to 1. */
    public val coneConstant: Double

    /** Metres from the tip of the fan to the equator. */
    private val equatorRadius: Double

    /** Metres from the tip of the fan to the latitude of origin. */
    private val originRadius: Double

    override val area: Bounds = Bounds(
        centralMeridian - MAX_LONGITUDE_DIFFERENCE, if (isNorth) -BEYOND_EQUATOR else -90.0,
        centralMeridian + MAX_LONGITUDE_DIFFERENCE, if (isNorth) 90.0 else BEYOND_EQUATOR,
    )
    override val bounds: Bounds

    init {
        require(abs(firstParallel) < 90.0 && abs(secondParallel) < 90.0) {
            "The standard parallels must lie between the poles, but were $firstParallel and $secondParallel"
        }
        require(abs(firstParallel + secondParallel) >= 1.0) {
            "The standard parallels must not lie at the same distance from the equator on both sides"
        }
        val sign = if (isNorth) 1.0 else -1.0
        val first = sign * firstParallel
        val second = sign * secondParallel
        // For parallels this close, a cone that touches the earth between them is the same to 1e-12.
        coneConstant = if (abs(first - second) < 1e-4) {
            sin((first + second) / 2.0 * DEGREES_TO_RADIANS)
        } else {
            ln(ellipsoid.parallelRadius(first) / ellipsoid.parallelRadius(second)) /
                ln(ellipsoid.halfColatitudeTangent(first) / ellipsoid.halfColatitudeTangent(second))
        }
        equatorRadius = scale * ellipsoid.semiMajorAxis * ellipsoid.parallelRadius(first) /
            (coneConstant * ellipsoid.halfColatitudeTangent(first).pow(coneConstant))
        require(sign * originLatitude > -90.0 && sign * originLatitude <= 90.0) {
            "The latitude of origin can't be on the map, but was $originLatitude"
        }
        originRadius = radius(sign * originLatitude)

        val reach = radius(-BEYOND_EQUATOR)
        val turn = coneConstant * MAX_LONGITUDE_DIFFERENCE * DEGREES_TO_RADIANS
        val halfWidth = if (turn >= PI / 2.0) reach else reach * sin(turn)
        val top = originRadius + if (turn > PI / 2.0) -reach * cos(turn) else 0.0
        val bottom = originRadius - reach
        bounds = Bounds(
            falseEasting - halfWidth, falseNorthing + if (isNorth) bottom else -top,
            falseEasting + halfWidth, falseNorthing + if (isNorth) top else -bottom,
        )
    }

    /** Metres from the tip of the fan to a latitude on its side of the equator. */
    private fun radius(latitude: Double): Double = equatorRadius * exp(coneConstant * ln(ellipsoid.halfColatitudeTangent(latitude)))

    override fun forward(
        source: DoubleArray,
        sourceOffset: Int,
        target: DoubleArray,
        targetOffset: Int,
        count: Int,
    ) {
        val sign = if (isNorth) 1.0 else -1.0
        for (i in 0 until count) {
            var difference = source[2 * (sourceOffset + i)] - centralMeridian
            difference -= 360.0 * round(difference / 360.0)
            val latitude = sign * source[2 * (sourceOffset + i) + 1]
            val at = 2 * (targetOffset + i)
            if (abs(difference) <= MAX_LONGITUDE_DIFFERENCE && latitude >= -BEYOND_EQUATOR && latitude <= 90.0) {
                val radius = radius(latitude)
                val turn = coneConstant * difference * DEGREES_TO_RADIANS
                target[at] = falseEasting + radius * fastSin(turn)
                target[at + 1] = falseNorthing + sign * (originRadius - radius * fastCos(turn))
            } else {
                target[at] = Double.NaN
                target[at + 1] = Double.NaN
            }
        }
    }

    /** Between the two sides of the fan there is no place, and the result is `NaN, NaN`. */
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
            val down = originRadius - sign * (source[2 * (sourceOffset + i) + 1] - falseNorthing)
            val at = 2 * (targetOffset + i)
            val t = (hypot(x, down) / equatorRadius).pow(1.0 / coneConstant)
            val difference = if (t == 0.0) 0.0 else atan2(x, down) * RADIANS_TO_DEGREES / coneConstant
            if (abs(difference) <= 180.0) {
                val latitude = if (t == 0.0) 90.0 else atan(ellipsoid.geographicTangent((1.0 / t - t) / 2.0)) * RADIANS_TO_DEGREES
                target[at] = normalizeLongitude(centralMeridian + difference)
                target[at + 1] = sign * latitude
            } else {
                target[at] = Double.NaN
                target[at + 1] = Double.NaN
            }
        }
    }

    public companion object {
        /** Leaves a gap in the fan, on the other side of the earth. */
        public const val MAX_LONGITUDE_DIFFERENCE: Double = 150.0

        /** Further away the map would grow without end. */
        public const val BEYOND_EQUATOR: Double = 30.0

        private const val HALF_SPACING = 10.0
        private const val MIN_MIDDLE = 20.0
        private const val MAX_MIDDLE = 70.0

        /**
         * A map for the surroundings of a place: its meridian, in whole degrees, runs straight up, and the
         * standard parallels lie 10 degrees north and south of it. Near the equator and the poles, where
         * a cone doesn't fit well, they are 10 and 30 or 60 and 80 degrees.
         */
        public fun around(longitude: Double, latitude: Double): LambertConformalConic {
            val sign = if (latitude >= 0.0) 1.0 else -1.0
            val meridian = normalizeLongitude(round(longitude))
            val middle = sign * round(abs(latitude)).coerceIn(MIN_MIDDLE, MAX_MIDDLE)
            val south = middle - HALF_SPACING
            val north = middle + HALF_SPACING
            return LambertConformalConic(
                meridian, middle, south, north,
                name = "Lambert conformal conic ${longitudeText(meridian, 0)}, ${latitudeText(south, 0)} and ${latitudeText(north, 0)}",
            )
        }
    }
}
