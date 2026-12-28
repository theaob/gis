package aob.gis.projection

import aob.gis.math.fastTan
import kotlin.math.abs
import kotlin.math.asinh
import kotlin.math.atan
import kotlin.math.atanh
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.round
import kotlin.math.sin
import kotlin.math.sinh
import kotlin.math.sqrt

internal const val DEGREES_TO_RADIANS: Double = kotlin.math.PI / 180.0
internal const val RADIANS_TO_DEGREES: Double = 180.0 / kotlin.math.PI

/** The WGS 84 ellipsoid as constants, for code that knows no other. */
internal object Wgs84 {
    const val A: Double = 6378137.0
    const val F: Double = 1.0 / 298.257223563
    const val E2: Double = F * (2.0 - F)
    val E: Double = sqrt(E2)
}

/**
 * The shape of the earth that a datum uses, slightly flattened at the poles.
 *
 * @param semiMajorAxis the radius of the equator in metres.
 * @param inverseFlattening the usual way to tell how flat it is, such as 298.257223563, or 0 for a ball.
 */
public class Ellipsoid(public val semiMajorAxis: Double, public val inverseFlattening: Double) {
    init {
        require(semiMajorAxis > 0.0 && (inverseFlattening == 0.0 || inverseFlattening > 1.0)) {
            "No such ellipsoid: $semiMajorAxis, $inverseFlattening"
        }
    }

    internal val flattening: Double = if (inverseFlattening == 0.0) 0.0 else 1.0 / inverseFlattening

    /** The square of the eccentricity. */
    internal val e2: Double = flattening * (2.0 - flattening)
    internal val e: Double = sqrt(e2)

    override fun equals(other: Any?): Boolean =
        other is Ellipsoid && other.semiMajorAxis == semiMajorAxis && other.inverseFlattening == inverseFlattening

    override fun hashCode(): Int = 31 * semiMajorAxis.hashCode() + inverseFlattening.hashCode()

    /** Tangent of the conformal latitude, from the tangent of the geographic latitude. */
    internal fun conformalTangent(tau: Double): Double {
        val secant = sqrt(1.0 + tau * tau)
        val sigma = conformalShift(tau / secant)
        return tau * sqrt(1.0 + sigma * sigma) - sigma * secant
    }

    /** The sinh of [e] times the atanh of [e] times a sine. */
    private fun conformalShift(sine: Double): Double {
        // For a body as round as the earth, a few terms of both series are exact.
        if (e2 > 0.01) return sinh(e * atanh(e * sine))
        val z = e2 * sine * sine
        val x = e2 * sine * (1.0 + z * (1.0 / 3 + z * (1.0 / 5 + z * (1.0 / 7 + z * (1.0 / 9 + z * (1.0 / 11 + z / 13))))))
        return x * (1.0 + x * x / 6.0 * (1.0 + x * x / 20.0))
    }

    /** Inverse of [conformalTangent], by Newton's method (Karney 2011, equations 19 to 21). */
    internal fun geographicTangent(tauPrime: Double): Double {
        var tau = tauPrime / (1.0 - e2)
        // Two or three rounds reach full precision; the limit only guards against bad input.
        repeat(6) {
            val guess = conformalTangent(tau)
            val step = (tauPrime - guess) / sqrt(1.0 + guess * guess) *
                (1.0 + (1.0 - e2) * tau * tau) / ((1.0 - e2) * sqrt(1.0 + tau * tau))
            tau += step
            if (abs(step) <= 1e-15 * maxOf(1.0, abs(tau))) return tau
        }
        return tau
    }

    /** How far north a latitude in degrees is on a Mercator map of an earth with radius 1. */
    internal fun isometricLatitude(latitude: Double): Double = asinh(conformalTangent(fastTan(latitude * DEGREES_TO_RADIANS)))

    /** Inverse of [isometricLatitude]. */
    internal fun latitudeOfIsometric(psi: Double): Double = atan(geographicTangent(sinh(psi))) * RADIANS_TO_DEGREES

    /** Tangent of half the angle between the north pole and the conformal latitude, given the latitude in degrees. */
    internal fun halfColatitudeTangent(latitude: Double): Double {
        if (latitude == 90.0) return 0.0
        val tau = conformalTangent(fastTan(latitude * DEGREES_TO_RADIANS))
        val secant = sqrt(1.0 + tau * tau)
        // South of the equator the sum would lose digits.
        return if (tau >= 0.0) 1.0 / (tau + secant) else secant - tau
    }

    /** Radius of a circle of latitude, where the equator has 1. */
    internal fun parallelRadius(latitude: Double): Double {
        val sine = sin(latitude * DEGREES_TO_RADIANS)
        return cos(latitude * DEGREES_TO_RADIANS) / sqrt(1.0 - e2 * sine * sine)
    }

    /** Grows with the area between the equator and a latitude, given its sine. */
    internal fun authalic(sine: Double): Double =
        sine / (1.0 - e2 * sine * sine) + if (e == 0.0) sine else atanh(e * sine) / e

    /** [authalic] at the north pole. */
    internal val authalicPole: Double = authalic(1.0)

    /** Inverse of [authalic], by Newton's method. It is almost a straight line, also at the poles. */
    internal fun sineOfLatitude(q: Double): Double {
        var sine = q / authalicPole
        // Three rounds reach full precision anywhere on the earth.
        repeat(3) {
            val w = 1.0 - e2 * sine * sine
            sine += (q - authalic(sine)) * w * w / 2.0
        }
        return sine
    }

    public companion object {
        public val WGS84: Ellipsoid = Ellipsoid(Wgs84.A, 298.257223563)
    }
}

/** Difference of two longitudes in degrees, in the range -180 to 180. */
internal fun longitudeDifference(longitude: Double, origin: Double): Double {
    val difference = longitude - origin
    return when {
        difference > 180.0 -> difference - 360.0
        difference < -180.0 -> difference + 360.0
        else -> difference
    }
}

/** Longitude in degrees, brought back into the range -180 to 180. */
internal fun normalizeLongitude(longitude: Double): Double = longitudeDifference(longitude, 0.0)

/** A longitude for people, such as `29°E`. */
internal fun longitudeText(degrees: Double, decimals: Int): String = degreesText(degrees, decimals, "E", "W")

/** A latitude for people, such as `41.01°N`. */
internal fun latitudeText(degrees: Double, decimals: Int): String = degreesText(degrees, decimals, "N", "S")

private fun degreesText(degrees: Double, decimals: Int, positive: String, negative: String): String {
    val factor = 10.0.pow(decimals)
    val units = round(abs(degrees) * factor).toLong()
    val whole = units / factor.toLong()
    val rest = units % factor.toLong()
    val number = if (rest == 0L) "$whole" else "$whole.${rest.toString().padStart(decimals, '0')}"
    return "$number°${if (units == 0L) "" else if (degrees > 0) positive else negative}"
}
