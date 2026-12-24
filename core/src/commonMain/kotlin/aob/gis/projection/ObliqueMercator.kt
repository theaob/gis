package aob.gis.projection

import aob.gis.geometry.Bounds
import kotlin.math.abs
import kotlin.math.asin
import kotlin.math.atan
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.cosh
import kotlin.math.ln
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sinh
import kotlin.math.sqrt
import kotlin.math.withSign

/**
 * Hotine's oblique Mercator projection, for countries that are long in a slanting direction. It is true
 * to scale near a line through one place. Switzerland and Malaysia use it, and Alaska for its coast.
 *
 * It shows [MAX_LONGITUDE_DIFFERENCE] degrees to both sides of that place.
 *
 * @param longitude the place in the middle, in degrees.
 * @param latitude the same. It can't be on the equator or at a pole.
 * @param azimuth the direction of the line at that place, clockwise from north.
 * @param gridAngle how far the map is turned back, usually the same as [azimuth] or a little different.
 * @param scale the scale along the line.
 * @param startsInMiddle true if x and y are [falseEasting] and [falseNorthing] in the middle (variant B of the
 *   EPSG register), and false if they are so where the line crosses the equator of the projection (variant A).
 * @param ellipsoid the shape of the earth that longitudes and latitudes refer to.
 */
public class ObliqueMercator(
    public val longitude: Double,
    public val latitude: Double,
    public val azimuth: Double,
    gridAngle: Double = azimuth,
    scale: Double = 1.0,
    private val falseEasting: Double = 0.0,
    private val falseNorthing: Double = 0.0,
    startsInMiddle: Boolean = true,
    override val name: String = "Oblique Mercator",
    private val ellipsoid: Ellipsoid = Ellipsoid.WGS84,
) : Projection {
    // Names as in the formulas of the register's guidance note 7-2.
    private val b: Double
    private val a: Double
    private val logH: Double
    private val lineSine: Double
    private val lineCosine: Double
    private val start: Double
    private val along: Double
    private val gridSine = sin(gridAngle * DEGREES_TO_RADIANS)
    private val gridCosine = cos(gridAngle * DEGREES_TO_RADIANS)

    init {
        require(latitude != 0.0 && abs(latitude) < 90.0) { "The middle can't be on the equator or at a pole" }
        val e2 = ellipsoid.e2
        val sine = sin(latitude * DEGREES_TO_RADIANS)
        val cosine = cos(latitude * DEGREES_TO_RADIANS)
        b = sqrt(1.0 + e2 * cosine.pow(4) / (1.0 - e2))
        a = ellipsoid.semiMajorAxis * b * scale * sqrt(1.0 - e2) / (1.0 - e2 * sine * sine)
        val d = maxOf(b * sqrt(1.0 - e2) / (cosine * sqrt(1.0 - e2 * sine * sine)), 1.0)
        val root = sqrt(d * d - 1.0)
        val f = d + root.withSign(latitude)
        logH = ln(f) - b * ellipsoid.isometricLatitude(latitude)
        lineSine = sin(azimuth * DEGREES_TO_RADIANS) / d
        lineCosine = sqrt(1.0 - lineSine * lineSine)
        start = longitude - asin(((f - 1.0 / f) / 2.0 * lineSine / lineCosine).coerceIn(-1.0, 1.0)) / b * RADIANS_TO_DEGREES
        along = when {
            !startsInMiddle -> 0.0
            abs(azimuth) == 90.0 -> a * (longitude - start) * DEGREES_TO_RADIANS
            else -> abs(a / b * atan(root / cos(azimuth * DEGREES_TO_RADIANS))).withSign(latitude)
        }
    }

    override val area: Bounds =
        Bounds(longitude - MAX_LONGITUDE_DIFFERENCE, -MAX_LATITUDE, longitude + MAX_LONGITUDE_DIFFERENCE, MAX_LATITUDE)
    override val bounds: Bounds = boundsOf(area)

    override fun forward(source: DoubleArray, sourceOffset: Int, target: DoubleArray, targetOffset: Int, count: Int) {
        for (i in 0 until count) {
            val difference = longitudeDifference(source[2 * (sourceOffset + i)], longitude)
            val place = source[2 * (sourceOffset + i) + 1]
            val at = 2 * (targetOffset + i)
            if (!(abs(difference) <= MAX_LONGITUDE_DIFFERENCE && abs(place) <= MAX_LATITUDE)) {
                target[at] = Double.NaN
                target[at + 1] = Double.NaN
                continue
            }
            val turn = b * (difference + longitude - start) * DEGREES_TO_RADIANS
            val q = logH + b * ellipsoid.isometricLatitude(place)
            val s = sinh(q)
            val w = sin(turn)
            val share = (s * lineSine - w * lineCosine) / cosh(q)
            val v = a / (2.0 * b) * ln((1.0 - share) / (1.0 + share))
            val u = a / b * atan2(s * lineCosine + w * lineSine, cos(turn)) - along
            target[at] = falseEasting + v * gridCosine + u * gridSine
            target[at + 1] = falseNorthing + u * gridCosine - v * gridSine
        }
    }

    override fun inverse(source: DoubleArray, sourceOffset: Int, target: DoubleArray, targetOffset: Int, count: Int) {
        for (i in 0 until count) {
            val x = source[2 * (sourceOffset + i)] - falseEasting
            val y = source[2 * (sourceOffset + i) + 1] - falseNorthing
            val at = 2 * (targetOffset + i)
            val v = -b / a * (x * gridCosine - y * gridSine)
            val u = b / a * (y * gridCosine + x * gridSine + along)
            val s = sinh(v)
            val w = sin(u)
            val share = (w * lineCosine + s * lineSine) / cosh(v)
            val height = (0.5 * ln((1.0 + share) / (1.0 - share)) - logH) / b
            target[at] = normalizeLongitude(start - atan2(s * lineCosine - w * lineSine, cos(u)) / b * RADIANS_TO_DEGREES)
            target[at + 1] = ellipsoid.latitudeOfIsometric(height)
        }
    }

    public companion object {
        public const val MAX_LONGITUDE_DIFFERENCE: Double = 40.0
        private const val MAX_LATITUDE = 85.0
    }
}
