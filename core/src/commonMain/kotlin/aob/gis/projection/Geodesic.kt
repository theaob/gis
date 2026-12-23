package aob.gis.projection

import kotlin.math.abs
import kotlin.math.asin
import kotlin.math.atan
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tan

/** Direction and length of the shortest way from one position to another. */
public class GeodesicLine(
    /** Metres on the ground. */
    public val distance: Double,
    /** Direction at the start, in degrees clockwise from north, from 0 to 360. */
    public val bearing: Double,
)

/**
 * Distances and directions on the WGS 84 ellipsoid (Vincenty 1975), accurate to less than a
 * millimetre.
 */
public object Geodesic {
    private const val B = Wgs84.A * (1.0 - Wgs84.F)
    private const val SECOND_ECCENTRICITY_2 = (Wgs84.A * Wgs84.A - B * B) / (B * B)
    private const val MEAN_RADIUS = 6371008.8

    /**
     * Writes the longitude and latitude that lie [distance] metres away on course [bearing] into
     * [target], at point [targetOffset]. The longitude is between -180 and 180.
     */
    public fun destination(
        longitude: Double,
        latitude: Double,
        bearing: Double,
        distance: Double,
        target: DoubleArray,
        targetOffset: Int = 0,
    ) {
        val alpha = bearing * DEGREES_TO_RADIANS
        val sinAlpha1 = sin(alpha)
        val cosAlpha1 = cos(alpha)
        val tanU1 = (1.0 - Wgs84.F) * tan(latitude * DEGREES_TO_RADIANS)
        val cosU1 = 1.0 / sqrt(1.0 + tanU1 * tanU1)
        val sinU1 = tanU1 * cosU1
        val sigma1 = atan2(tanU1, cosAlpha1)
        val sinAlpha = cosU1 * sinAlpha1
        val cos2Alpha = 1.0 - sinAlpha * sinAlpha
        val u2 = cos2Alpha * SECOND_ECCENTRICITY_2
        val a = seriesA(u2)
        val b = seriesB(u2)

        val base = distance / (B * a)
        var sigma = base
        for (round in 0 until MAX_ROUNDS) {
            val cos2Middle = cos(2.0 * sigma1 + sigma)
            val next = base + correction(b, sin(sigma), cos(sigma), cos2Middle)
            val done = abs(next - sigma) < 1e-13
            sigma = next
            if (done) break
        }
        val sinSigma = sin(sigma)
        val cosSigma = cos(sigma)
        val cos2Middle = cos(2.0 * sigma1 + sigma)
        val across = sinU1 * sinSigma - cosU1 * cosSigma * cosAlpha1
        val latitude2 = atan2(
            sinU1 * cosSigma + cosU1 * sinSigma * cosAlpha1,
            (1.0 - Wgs84.F) * hypot(sinAlpha, across),
        )
        val lambda = atan2(sinSigma * sinAlpha1, cosU1 * cosSigma - sinU1 * sinSigma * cosAlpha1)
        val difference = lambda - longitudeCorrection(sinAlpha, cos2Alpha, sigma, sinSigma, cosSigma, cos2Middle)
        target[2 * targetOffset] = normalizeLongitude(normalizeLongitude(longitude) + difference * RADIANS_TO_DEGREES)
        target[2 * targetOffset + 1] = latitude2 * RADIANS_TO_DEGREES
    }

    /**
     * The shortest way between two positions. Between places on nearly opposite sides of the earth
     * the method has no result, and this falls back to a sphere, which is within 0.6 %.
     */
    public fun between(
        fromLongitude: Double,
        fromLatitude: Double,
        toLongitude: Double,
        toLatitude: Double,
    ): GeodesicLine {
        if (fromLatitude == toLatitude && fromLongitude == toLongitude) return GeodesicLine(0.0, 0.0)
        val difference = normalizeLongitude(normalizeLongitude(toLongitude) - normalizeLongitude(fromLongitude)) *
            DEGREES_TO_RADIANS
        val u1 = atan((1.0 - Wgs84.F) * tan(fromLatitude * DEGREES_TO_RADIANS))
        val u2 = atan((1.0 - Wgs84.F) * tan(toLatitude * DEGREES_TO_RADIANS))
        val sinU1 = sin(u1)
        val cosU1 = cos(u1)
        val sinU2 = sin(u2)
        val cosU2 = cos(u2)

        var lambda = difference
        for (round in 0 until MAX_ROUNDS) {
            val sinLambda = sin(lambda)
            val cosLambda = cos(lambda)
            val sinSigma = hypot(cosU2 * sinLambda, cosU1 * sinU2 - sinU1 * cosU2 * cosLambda)
            if (sinSigma == 0.0) return GeodesicLine(0.0, 0.0)
            val cosSigma = sinU1 * sinU2 + cosU1 * cosU2 * cosLambda
            val sigma = atan2(sinSigma, cosSigma)
            val sinAlpha = cosU1 * cosU2 * sinLambda / sinSigma
            val cos2Alpha = 1.0 - sinAlpha * sinAlpha
            // On the equator there is no middle latitude to correct for.
            val cos2Middle = if (cos2Alpha < 1e-15) 0.0 else cosSigma - 2.0 * sinU1 * sinU2 / cos2Alpha
            val next = difference + longitudeCorrection(sinAlpha, cos2Alpha, sigma, sinSigma, cosSigma, cos2Middle)
            val done = abs(next - lambda) < 1e-12
            lambda = next
            if (abs(lambda) > kotlin.math.PI) break
            if (!done) continue
            val square = cos2Alpha * SECOND_ECCENTRICITY_2
            val length = B * seriesA(square) * (sigma - correction(seriesB(square), sinSigma, cosSigma, cos2Middle))
            return GeodesicLine(length, bearing(sinU1, cosU1, sinU2, cosU2, lambda))
        }
        return onSphere(fromLatitude, toLatitude, difference)
    }

    private fun onSphere(latitude1: Double, latitude2: Double, difference: Double): GeodesicLine {
        val phi1 = latitude1 * DEGREES_TO_RADIANS
        val phi2 = latitude2 * DEGREES_TO_RADIANS
        val halfPhi = sin((phi2 - phi1) / 2)
        val halfLambda = sin(difference / 2)
        val h = halfPhi * halfPhi + cos(phi1) * cos(phi2) * halfLambda * halfLambda
        return GeodesicLine(
            2.0 * MEAN_RADIUS * asin(sqrt(h.coerceIn(0.0, 1.0))),
            bearing(sin(phi1), cos(phi1), sin(phi2), cos(phi2), difference),
        )
    }

    private fun bearing(sin1: Double, cos1: Double, sin2: Double, cos2: Double, lambda: Double): Double {
        val degrees = atan2(cos2 * sin(lambda), cos1 * sin2 - sin1 * cos2 * cos(lambda)) * RADIANS_TO_DEGREES
        return if (degrees < 0.0) degrees + 360.0 else degrees
    }

    private fun seriesA(u2: Double) = 1.0 + u2 / 16384.0 * (4096.0 + u2 * (-768.0 + u2 * (320.0 - 175.0 * u2)))
    private fun seriesB(u2: Double) = u2 / 1024.0 * (256.0 + u2 * (-128.0 + u2 * (74.0 - 47.0 * u2)))

    private fun correction(b: Double, sinSigma: Double, cosSigma: Double, cos2Middle: Double): Double {
        val square = 2.0 * cos2Middle * cos2Middle
        return b * sinSigma * (
            cos2Middle + b / 4.0 * (
                cosSigma * (square - 1.0) -
                    b / 6.0 * cos2Middle * (4.0 * sinSigma * sinSigma - 3.0) * (2.0 * square - 3.0)
                )
            )
    }

    private fun longitudeCorrection(
        sinAlpha: Double, cos2Alpha: Double, sigma: Double, sinSigma: Double, cosSigma: Double, cos2Middle: Double,
    ): Double {
        val f = Wgs84.F
        val c = f / 16.0 * cos2Alpha * (4.0 + f * (4.0 - 3.0 * cos2Alpha))
        return (1.0 - c) * f * sinAlpha *
            (sigma + c * sinSigma * (cos2Middle + c * cosSigma * (2.0 * cos2Middle * cos2Middle - 1.0)))
    }

    private const val MAX_ROUNDS = 100
}
