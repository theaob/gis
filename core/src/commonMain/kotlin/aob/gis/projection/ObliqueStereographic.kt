package aob.gis.projection

import aob.gis.geometry.Bounds
import kotlin.math.abs
import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.cosh
import kotlin.math.hypot
import kotlin.math.ln
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tanh

/**
 * The oblique stereographic projection around any place, in the version of the EPSG register: the
 * ellipsoid goes to a ball first, and from there to the map. The Netherlands and Romania use it.
 *
 * It shows everything up to 90 degrees from the middle.
 *
 * @param longitude the place in the middle, in degrees.
 * @param latitude the same. For a pole, there is [PolarStereographic].
 * @param scale the scale in the middle.
 * @param ellipsoid the shape of the earth that longitudes and latitudes refer to.
 */
public class ObliqueStereographic(
    public val longitude: Double,
    public val latitude: Double,
    scale: Double = 1.0,
    private val falseEasting: Double = 0.0,
    private val falseNorthing: Double = 0.0,
    override val name: String = "Oblique stereographic",
    private val ellipsoid: Ellipsoid = Ellipsoid.WGS84,
) : Projection {
    /** Longitudes grow by this much on the ball. */
    private val growth: Double

    /** Natural logarithm of the constant that fits the ball to the middle of the map. */
    private val shift: Double
    private val middleSine: Double
    private val middleCosine: Double

    /** Twice the radius of the ball, on the scale of the map. */
    private val diameter: Double

    init {
        require(abs(latitude) < 90.0) { "The middle can't be a pole, but was $latitude" }
        val e2 = ellipsoid.e2
        val sine = sin(latitude * DEGREES_TO_RADIANS)
        growth = sqrt(1.0 + e2 * cos(latitude * DEGREES_TO_RADIANS).pow(4) / (1.0 - e2))
        val first = tanh(growth * ellipsoid.isometricLatitude(latitude))
        shift = ln((growth + sine) * (1.0 - first) / ((growth - sine) * (1.0 + first)))
        middleSine = tanh(shift / 2.0 + growth * ellipsoid.isometricLatitude(latitude))
        middleCosine = sqrt(1.0 - middleSine * middleSine)
        diameter = 2.0 * scale * ellipsoid.semiMajorAxis * sqrt(1.0 - e2) / (1.0 - e2 * sine * sine)
    }

    override val area: Bounds = Bounds(longitude - 180.0, -90.0, longitude + 180.0, 90.0)
    override val bounds: Bounds =
        Bounds(falseEasting - diameter, falseNorthing - diameter, falseEasting + diameter, falseNorthing + diameter)

    override fun forward(source: DoubleArray, sourceOffset: Int, target: DoubleArray, targetOffset: Int, count: Int) {
        for (i in 0 until count) {
            val difference = longitudeDifference(source[2 * (sourceOffset + i)], longitude) * growth * DEGREES_TO_RADIANS
            val place = source[2 * (sourceOffset + i) + 1]
            val at = 2 * (targetOffset + i)
            val height = shift / 2.0 + growth * ellipsoid.isometricLatitude(place)
            val sine = tanh(height)
            val cosine = 1.0 / cosh(height)
            val across = cosine * cos(difference)
            val near = middleSine * sine + middleCosine * across
            if (abs(place) <= 90.0 && near >= 0.0) {
                target[at] = falseEasting + diameter * cosine * sin(difference) / (1.0 + near)
                target[at + 1] = falseNorthing + diameter * (middleCosine * sine - middleSine * across) / (1.0 + near)
            } else {
                target[at] = Double.NaN
                target[at + 1] = Double.NaN
            }
        }
    }

    override fun inverse(source: DoubleArray, sourceOffset: Int, target: DoubleArray, targetOffset: Int, count: Int) {
        for (i in 0 until count) {
            val x = (source[2 * (sourceOffset + i)] - falseEasting) / diameter
            val y = (source[2 * (sourceOffset + i) + 1] - falseNorthing) / diameter
            val at = 2 * (targetOffset + i)
            val square = hypot(x, y).pow(2)
            // The rules for half angles give sine and cosine without an angle.
            val sine = 2.0 / (1.0 + square)
            val cosine = (1.0 - square) / (1.0 + square)
            val high = (cosine * middleSine + y * sine * middleCosine).coerceIn(-1.0, 1.0)
            val difference = atan2(x * sine, middleCosine * cosine - y * middleSine * sine)
            target[at] = normalizeLongitude(longitude + difference / growth * RADIANS_TO_DEGREES)
            target[at + 1] = if (abs(high) == 1.0) {
                asin(high) * RADIANS_TO_DEGREES
            } else {
                ellipsoid.latitudeOfIsometric((0.5 * ln((1.0 + high) / (1.0 - high)) - shift / 2.0) / growth)
            }
        }
    }
}
