package aob.gis.projection

import kotlin.math.abs
import kotlin.math.atanh
import kotlin.math.pow
import kotlin.math.round
import kotlin.math.sinh
import kotlin.math.sqrt
import kotlin.math.tan

internal const val DEGREES_TO_RADIANS: Double = kotlin.math.PI / 180.0
internal const val RADIANS_TO_DEGREES: Double = 180.0 / kotlin.math.PI

/** The WGS 84 ellipsoid, and the conformal latitude that the ellipsoidal projections share. */
internal object Wgs84 {
    const val A: Double = 6378137.0
    const val F: Double = 1.0 / 298.257223563
    const val E2: Double = F * (2.0 - F)
    val E: Double = sqrt(E2)

    /** Tangent of the conformal latitude, from the tangent of the geographic latitude. */
    fun conformalTangent(tau: Double): Double {
        val secant = sqrt(1.0 + tau * tau)
        val sigma = sinh(E * atanh(E * tau / secant))
        return tau * sqrt(1.0 + sigma * sigma) - sigma * secant
    }

    /** Inverse of [conformalTangent], by Newton's method (Karney 2011, equations 19 to 21). */
    fun geographicTangent(tauPrime: Double): Double {
        var tau = tauPrime / (1.0 - E2)
        // Two or three rounds reach full precision; the limit only guards against bad input.
        repeat(6) {
            val guess = conformalTangent(tau)
            val step = (tauPrime - guess) / sqrt(1.0 + guess * guess) *
                (1.0 + (1.0 - E2) * tau * tau) / ((1.0 - E2) * sqrt(1.0 + tau * tau))
            tau += step
            if (abs(step) <= 1e-15 * maxOf(1.0, abs(tau))) return tau
        }
        return tau
    }

    /** Tangent of half the angle between the north pole and the conformal latitude, given the latitude in degrees. */
    fun halfColatitudeTangent(latitude: Double): Double {
        if (latitude == 90.0) return 0.0
        val tau = conformalTangent(tan(latitude * DEGREES_TO_RADIANS))
        val secant = sqrt(1.0 + tau * tau)
        // South of the equator the sum would lose digits.
        return if (tau >= 0.0) 1.0 / (tau + secant) else secant - tau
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
