package aob.gis.projection

import aob.gis.geometry.Bounds
import aob.gis.math.fastCos
import aob.gis.math.fastSin
import aob.gis.math.fastTan
import kotlin.math.abs
import kotlin.math.asinh
import kotlin.math.atan
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.cosh
import kotlin.math.floor
import kotlin.math.PI
import kotlin.math.sin
import kotlin.math.sinh
import kotlin.math.sqrt
import kotlin.math.tan

/**
 * Ellipsoidal transverse Mercator, the projection behind UTM and many national grids.
 *
 * Uses Krüger's series to sixth order (Karney 2011, "Transverse Mercator with an accuracy of a few
 * nanometers"). It shows points up to [MAX_LONGITUDE_DIFFERENCE] degrees from the central meridian.
 *
 * @param originLatitude the latitude where y is [falseNorthing] on the central meridian.
 * @param ellipsoid the shape of the earth that longitudes and latitudes refer to.
 */
public class TransverseMercator(
    override val name: String,
    private val centralMeridian: Double,
    scale: Double,
    private val falseEasting: Double,
    falseNorthing: Double,
    originLatitude: Double = 0.0,
    private val ellipsoid: Ellipsoid = Ellipsoid.WGS84,
) : Projection {
    private val series = if (ellipsoid == Ellipsoid.WGS84) WGS84_SERIES else Series(ellipsoid)
    private val alpha = series.alpha
    private val beta = series.beta

    /** Metres on the map for one unit of the series. */
    private val radius = scale * series.rectifyingRadius
    private val equatorNorthing: Double

    override val bounds: Bounds
    override val area: Bounds =
        Bounds(centralMeridian - MAX_LONGITUDE_DIFFERENCE, -90.0, centralMeridian + MAX_LONGITUDE_DIFFERENCE, 90.0)

    init {
        val tau = ellipsoid.conformalTangent(tan(originLatitude * DEGREES_TO_RADIANS))
        var origin = 0.0
        if (originLatitude != 0.0) series(alpha, 1.0, atan(tau), 0.0) { xi, _ -> origin = xi }
        equatorNorthing = falseNorthing - radius * origin
        // The area is widest on the equator, where easting depends only on longitude.
        val edge = DoubleArray(2)
        forward(doubleArrayOf(centralMeridian + MAX_LONGITUDE_DIFFERENCE, 0.0), 0, edge, 0, 1)
        val halfWidth = edge[0] - falseEasting
        val halfHeight = radius * PI / 2.0
        bounds = Bounds(
            falseEasting - halfWidth,
            equatorNorthing - halfHeight,
            falseEasting + halfWidth,
            equatorNorthing + halfHeight,
        )
    }

    override fun forward(
        source: DoubleArray,
        sourceOffset: Int,
        target: DoubleArray,
        targetOffset: Int,
        count: Int,
    ) {
        for (i in 0 until count) {
            val latitude = source[2 * (sourceOffset + i) + 1]
            val difference = longitudeDifference(source[2 * (sourceOffset + i)], centralMeridian)
            val at = 2 * (targetOffset + i)
            if (!(abs(difference) <= MAX_LONGITUDE_DIFFERENCE && abs(latitude) <= 90.0)) {
                target[at] = Double.NaN
                target[at + 1] = Double.NaN
                continue
            }
            val tau = ellipsoid.conformalTangent(fastTan(latitude * DEGREES_TO_RADIANS))
            val lambda = difference * DEGREES_TO_RADIANS
            val cosLambda = fastCos(lambda)
            val xi = atan2(tau, cosLambda)
            val eta = asinh(fastSin(lambda) / sqrt(tau * tau + cosLambda * cosLambda))
            series(alpha, 1.0, xi, eta) { sumXi, sumEta ->
                target[at] = falseEasting + radius * sumEta
                target[at + 1] = equatorNorthing + radius * sumXi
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
            val eta = (x - falseEasting) / radius
            val xi = (y - equatorNorthing) / radius
            series(beta, -1.0, xi, eta) { sumXi, sumEta ->
                val sinhEta = sinh(sumEta)
                val cosXi = cos(sumXi)
                val tau = sin(sumXi) / sqrt(sinhEta * sinhEta + cosXi * cosXi)
                val longitude = centralMeridian + atan2(sinhEta, cosXi) * RADIANS_TO_DEGREES
                target[at] = normalizeLongitude(longitude)
                target[at + 1] = atan(ellipsoid.geographicTangent(tau)) * RADIANS_TO_DEGREES
            }
        }
    }

    public companion object {
        /** Beyond this the map is too distorted to use, although the series still holds. */
        public const val MAX_LONGITUDE_DIFFERENCE: Double = 40.0

        /** UTM zone [zone] (1 to 60) of the northern or southern hemisphere. */
        public fun utm(zone: Int, north: Boolean): TransverseMercator {
            require(zone in 1..60) { "UTM zone must be between 1 and 60, but was $zone" }
            return TransverseMercator(
                name = "UTM $zone${if (north) "N" else "S"}",
                centralMeridian = zone * 6.0 - 183.0,
                scale = 0.9996,
                falseEasting = 500_000.0,
                falseNorthing = if (north) 0.0 else 10_000_000.0,
            )
        }

        /** The UTM zone that covers a position, with the exceptions for Norway and Svalbard. */
        public fun utmFor(longitude: Double, latitude: Double): TransverseMercator =
            utm(utmZone(longitude, latitude), latitude >= 0.0)

        internal fun utmZone(longitude: Double, latitude: Double): Int {
            val lon = normalizeLongitude(longitude)
            if (latitude >= 56.0 && latitude < 64.0 && lon >= 3.0 && lon < 12.0) return 32
            if (latitude >= 72.0 && latitude < 84.0 && lon >= 0.0 && lon < 42.0) {
                return when {
                    lon < 9.0 -> 31
                    lon < 21.0 -> 33
                    lon < 33.0 -> 35
                    else -> 37
                }
            }
            return (floor((lon + 180.0) / 6.0).toInt() + 1).coerceIn(1, 60)
        }

        private val WGS84_SERIES = Series(Ellipsoid.WGS84)

        /**
         * Adds `sign * sum(c[k] * sin(2k * z))` to the complex number `z = xi + i * eta`.
         * Clenshaw's method needs the four slow functions only once instead of once per term.
         */
        private inline fun series(
            coefficients: DoubleArray,
            sign: Double,
            xi: Double,
            eta: Double,
            result: (xi: Double, eta: Double) -> Unit,
        ) {
            val sin = sin(2.0 * xi)
            val cos = cos(2.0 * xi)
            val sinh = sinh(2.0 * eta)
            val cosh = cosh(2.0 * eta)
            // 2 * cos(2z)
            val re = 2.0 * cos * cosh
            val im = -2.0 * sin * sinh
            var re1 = 0.0
            var im1 = 0.0
            var re2 = 0.0
            var im2 = 0.0
            for (k in coefficients.indices.reversed()) {
                val nextRe = re * re1 - im * im1 - re2 + coefficients[k]
                val nextIm = re * im1 + im * re1 - im2
                re2 = re1
                im2 = im1
                re1 = nextRe
                im1 = nextIm
            }
            // Multiplied by sin(2z)
            val sinRe = sin * cosh
            val sinIm = cos * sinh
            result(
                xi + sign * (sinRe * re1 - sinIm * im1),
                eta + sign * (sinRe * im1 + sinIm * re1),
            )
        }
    }

    /** The numbers of Krüger's series for one ellipsoid. */
    private class Series(ellipsoid: Ellipsoid) {
        private val n = ellipsoid.flattening / (2.0 - ellipsoid.flattening)

        val rectifyingRadius: Double =
            ellipsoid.semiMajorAxis / (1.0 + n) * polynomial(1.0, 0.0, 1.0 / 4, 0.0, 1.0 / 64, 0.0, 1.0 / 256)

        val alpha: DoubleArray = doubleArrayOf(
            polynomial(0.0, 1.0 / 2, -2.0 / 3, 5.0 / 16, 41.0 / 180, -127.0 / 288, 7891.0 / 37800),
            polynomial(0.0, 0.0, 13.0 / 48, -3.0 / 5, 557.0 / 1440, 281.0 / 630, -1983433.0 / 1935360),
            polynomial(0.0, 0.0, 0.0, 61.0 / 240, -103.0 / 140, 15061.0 / 26880, 167603.0 / 181440),
            polynomial(0.0, 0.0, 0.0, 0.0, 49561.0 / 161280, -179.0 / 168, 6601661.0 / 7257600),
            polynomial(0.0, 0.0, 0.0, 0.0, 0.0, 34729.0 / 80640, -3418889.0 / 1995840),
            polynomial(0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 212378941.0 / 319334400),
        )

        val beta: DoubleArray = doubleArrayOf(
            polynomial(0.0, 1.0 / 2, -2.0 / 3, 37.0 / 96, -1.0 / 360, -81.0 / 512, 96199.0 / 604800),
            polynomial(0.0, 0.0, 1.0 / 48, 1.0 / 15, -437.0 / 1440, 46.0 / 105, -1118711.0 / 3870720),
            polynomial(0.0, 0.0, 0.0, 17.0 / 480, -37.0 / 840, -209.0 / 4480, 5569.0 / 90720),
            polynomial(0.0, 0.0, 0.0, 0.0, 4397.0 / 161280, -11.0 / 504, -830251.0 / 7257600),
            polynomial(0.0, 0.0, 0.0, 0.0, 0.0, 4583.0 / 161280, -108847.0 / 3991680),
            polynomial(0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 20648693.0 / 638668800),
        )

        /** Value at [n] of the polynomial with these coefficients, lowest power first. */
        private fun polynomial(vararg coefficients: Double): Double {
            var sum = 0.0
            for (i in coefficients.indices.reversed()) sum = sum * n + coefficients[i]
            return sum
        }
    }
}
