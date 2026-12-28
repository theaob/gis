package aob.gis.projection

import aob.gis.math.fastCos
import aob.gis.math.fastSin
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.asin
import kotlin.math.atan
import kotlin.math.atan2
import kotlin.math.atanh
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.round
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
    ): GeodesicLine = solve(fromLongitude, fromLatitude, toLongitude, toLatitude, null)

    /**
     * Writes how far a place lies to the east and to the north of a fixed one into [target], along the
     * shortest way: the sine and the cosine of its bearing, times its distance. The result is `NaN` if
     * there is no such latitude, or if the place is clearly farther away than [maxDistance].
     *
     * It is [between] without creating objects, for whole maps.
     *
     * @param sinU1 sine of the reduced latitude of the fixed place, and [cosU1] its cosine.
     * @param longitudeDifference in degrees, from the fixed place.
     */
    internal fun offset(
        sinU1: Double, cosU1: Double, longitudeDifference: Double, latitude: Double, maxDistance: Double,
        target: DoubleArray, at: Int,
    ) {
        target[at] = Double.NaN
        target[at + 1] = Double.NaN
        if (!(abs(latitude) <= 90.0)) return
        val difference = (longitudeDifference - 360.0 * round(longitudeDifference / 360.0)) * DEGREES_TO_RADIANS
        val up = (1.0 - Wgs84.F) * fastSin(latitude * DEGREES_TO_RADIANS)
        val out = fastCos(latitude * DEGREES_TO_RADIANS)
        val length2 = 1.0 / sqrt(up * up + out * out)
        val cosU2 = out * length2
        val sinU2 = up * length2
        val sinDifference = fastSin(difference)
        val cosDifference = fastCos(difference)
        // What the longitude on the auxiliary sphere has more than on the earth, and what the last round made of it.
        var shift = 0.0
        var lastShift = 0.0
        var lastNext = 0.0
        var sinLambda = sinDifference
        var cosLambda = cosDifference
        var sigma = 0.0
        var lastSin = 0.0
        var lastCos = 0.0
        for (round in 0 until MAX_OFFSET_ROUNDS) {
            val east = cosU2 * sinLambda
            val north = cosU1 * sinU2 - sinU1 * cosU2 * cosLambda
            val sinSigma = sqrt(east * east + north * north)
            val cosSigma = sinU1 * sinU2 + cosU1 * cosU2 * cosLambda
            if (sinSigma == 0.0) {
                if (cosSigma < 0.0) return
                target[at] = 0.0
                target[at + 1] = 0.0
                return
            }
            if (round == 0) {
                sigma = atan2(sinSigma, cosSigma)
                // The ellipsoid changes a distance by less than 1 %.
                if (sigma * B > 1.01 * maxDistance) return
            } else {
                // The angle has hardly changed, so the change is easier to find than the angle.
                sigma += smallArcSine(sinSigma * lastCos - cosSigma * lastSin)
            }
            lastSin = sinSigma
            lastCos = cosSigma
            val sinAlpha = cosU1 * east / sinSigma
            val cos2Alpha = 1.0 - sinAlpha * sinAlpha
            val cos2Middle = if (cos2Alpha < 1e-15) 0.0 else cosSigma - 2.0 * sinU1 * sinU2 / cos2Alpha
            val next = longitudeCorrection(sinAlpha, cos2Alpha, sigma, sinSigma, cosSigma, cos2Middle)
            // Newton's method, with the slope between the last two rounds.
            val slope = if (round == 0) 0.0 else (next - lastNext) / (shift - lastShift)
            val change = (next - shift) / (1.0 - slope)
            if (abs(change) < 1e-10) {
                // So little that all angles follow it in a straight line.
                val eastNow = east + cosU2 * cosLambda * change
                val northNow = north + sinU1 * cosU2 * sinLambda * change
                val square = cos2Alpha * SECOND_ECCENTRICITY_2
                val length = B * seriesA(square) *
                    (sigma + sinAlpha * change - correction(seriesB(square), sinSigma, cosSigma, cos2Middle))
                val scale = length / sqrt(eastNow * eastNow + northNow * northNow)
                target[at] = scale * eastNow
                target[at + 1] = scale * northNow
                return
            }
            lastShift = shift
            lastNext = next
            shift += change
            // The shift is a hundredth of a radian at most, which needs only a few terms.
            val shift2 = shift * shift
            val sinShift = shift * (1.0 - shift2 / 6.0 * (1.0 - shift2 / 20.0))
            val cosShift = 1.0 - shift2 / 2.0 * (1.0 - shift2 / 12.0 * (1.0 - shift2 / 30.0))
            sinLambda = sinDifference * cosShift + cosDifference * sinShift
            cosLambda = cosDifference * cosShift - sinDifference * sinShift
        }
    }

    /** The arc sine of a number that is close to 0. */
    private fun smallArcSine(x: Double): Double {
        val z = x * x
        return x * (1.0 + z * (1.0 / 6 + z * (3.0 / 40 + z * (15.0 / 336))))
    }

    /** @param sphere gets the difference of longitude on the auxiliary sphere, in radians. */
    private fun solve(
        fromLongitude: Double, fromLatitude: Double, toLongitude: Double, toLatitude: Double, sphere: DoubleArray?,
    ): GeodesicLine {
        sphere?.set(0, 0.0)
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
            if (abs(lambda) > PI) break
            if (!done) continue
            sphere?.set(0, lambda)
            val square = cos2Alpha * SECOND_ECCENTRICITY_2
            val length = B * seriesA(square) * (sigma - correction(seriesB(square), sinSigma, cosSigma, cos2Middle))
            return GeodesicLine(length, bearing(sinU1, cosU1, sinU2, cosU2, lambda))
        }
        sphere?.set(0, difference)
        return onSphere(fromLatitude, toLatitude, difference)
    }

    /**
     * Square metres inside a ring of `longitude, latitude` pairs whose sides are the shortest ways
     * between its points. The last point need not repeat the first, and the direction does not
     * matter. Of the two parts that a ring divides the earth into, it is the smaller one.
     *
     * Where a ring crosses itself, parts that run the other way round count as negative.
     */
    public fun area(ring: DoubleArray): Double {
        require(ring.size % 2 == 0) { "Points are pairs of longitude and latitude" }
        val points = ring.size / 2
        if (points < 3) return 0.0
        smallArea(ring)?.let { return abs(it) }
        val sphere = DoubleArray(1)
        var sum = 0.0
        var turned = 0.0
        for (i in 0 until points) {
            val next = (i + 1) % points
            val longitude1 = ring[2 * i]
            val latitude1 = ring[2 * i + 1]
            val longitude2 = ring[2 * next]
            val latitude2 = ring[2 * next + 1]
            val way = solve(longitude1, latitude1, longitude2, latitude2, sphere)
            sum += areaToEquator(latitude1, latitude2, way.bearing, sphere[0])
            turned += normalizeLongitude(normalizeLongitude(longitude2) - normalizeLongitude(longitude1))
        }
        // Around a pole, the sum is the area between the ring and the equator.
        if (abs(turned) > 180.0) sum = HALF_EARTH - abs(sum)
        val area = abs(sum)
        return minOf(area, 2.0 * HALF_EARTH - area)
    }

    /**
     * The area of a ring no farther than [SMALL] from its first point, or null. So close, the earth
     * is flat to eight digits, while the difference of large areas would lose square metres.
     */
    private fun smallArea(ring: DoubleArray): Double? {
        // Rules out almost every larger ring without working out a distance.
        for (i in 1 until ring.size step 2) if (abs(ring[i] - ring[1]) > 0.01) return null
        var sum = 0.0
        var lastX = 0.0
        var lastY = 0.0
        for (i in 2 until ring.size step 2) {
            val way = between(ring[0], ring[1], ring[i], ring[i + 1])
            if (way.distance > SMALL) return null
            val x = way.distance * sin(way.bearing * DEGREES_TO_RADIANS)
            val y = way.distance * cos(way.bearing * DEGREES_TO_RADIANS)
            sum += lastX * y - x * lastY
            lastX = x
            lastY = y
        }
        return sum / 2.0
    }

    /**
     * The signed area between a line and the equator. On a sphere it is the excess of a four-sided
     * figure (Karney 2013, equation 60). The rest, which the flattening adds, is small and smooth, so
     * a few places along the line are enough to sum it up.
     */
    private fun areaToEquator(latitude1: Double, latitude2: Double, bearing: Double, omega: Double): Double {
        if (omega == 0.0) return 0.0
        val beta1 = atan((1.0 - Wgs84.F) * tan(latitude1 * DEGREES_TO_RADIANS))
        val beta2 = atan((1.0 - Wgs84.F) * tan(latitude2 * DEGREES_TO_RADIANS))
        val t1 = tan(beta1 / 2.0)
        val t2 = tan(beta2 / 2.0)
        val excess = 2.0 * atan2(sin(omega / 2.0) * (t1 + t2), cos(omega / 2.0) * (1.0 + t1 * t2))

        val alpha1 = bearing * DEGREES_TO_RADIANS
        val sinAlpha0 = sin(alpha1) * cos(beta1)
        val cosAlpha0 = hypot(cos(alpha1), sin(alpha1) * sin(beta1))
        val sigma1 = atan2(sin(beta1), cos(alpha1) * cos(beta1))
        val length = atan2(
            hypot(cos(beta2) * sin(omega), cos(beta1) * sin(beta2) - sin(beta1) * cos(beta2) * cos(omega)),
            sin(beta1) * sin(beta2) + cos(beta1) * cos(beta2) * cos(omega),
        )
        var rest = 0.0
        for (i in NODES.indices) {
            for (side in -1..1 step 2) {
                rest += WEIGHTS[i] * flatteningTerm(cosAlpha0 * sin(sigma1 + length * (1.0 + side * NODES[i]) / 2.0))
            }
        }
        return AUTHALIC_2 * excess + sinAlpha0 * rest * length / 2.0
    }

    /** What an ellipsoid has more than a sphere of the same area, by the sine of the reduced latitude. */
    private fun flatteningTerm(sine: Double): Double {
        // At a pole the term has a limit, which this comes close enough to.
        val cosine2 = maxOf(1.0 - sine * sine, 1e-6)
        val sinBeta = if (sine < 0) -sqrt(1.0 - cosine2) else sqrt(1.0 - cosine2)
        val root = sqrt(1.0 - Wgs84.E2 * cosine2)
        // The sine of the geographic latitude.
        val sinPhi = sinBeta / root
        val ellipsoid = B * B / 2.0 * (sinPhi / (1.0 - Wgs84.E2 * sinPhi * sinPhi) + atanh(Wgs84.E * sinPhi) / Wgs84.E)
        return (ellipsoid * root - AUTHALIC_2 * sinBeta) / cosine2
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

    /** Far more than any distance up to 15,000 km needs. */
    private const val MAX_OFFSET_ROUNDS = 30
    private const val SMALL = 1000.0

    /** Square of the radius of the sphere with the same area. */
    private val AUTHALIC_2 = Wgs84.A * Wgs84.A / 2.0 + B * B / 2.0 * atanh(Wgs84.E) / Wgs84.E
    private val HALF_EARTH = 2.0 * PI * AUTHALIC_2

    // Gauss-Legendre with 16 places, from the middle of a line to both sides.
    private val NODES = doubleArrayOf(0.09501250983763744, 0.2816035507792589, 0.45801677765722737, 0.6178762444026438, 0.755404408355003, 0.8656312023878318, 0.9445750230732326, 0.9894009349916499)
    private val WEIGHTS = doubleArrayOf(0.18945061045506864, 0.18260341504492364, 0.16915651939500265, 0.1495959888165767, 0.12462897125553407, 0.0951585116824926, 0.062253523938647456, 0.027152459411754176)
}
