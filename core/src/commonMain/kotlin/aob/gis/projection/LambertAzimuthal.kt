package aob.gis.projection

import aob.gis.geometry.Bounds
import kotlin.math.abs
import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Lambert's azimuthal equal-area projection, a disc around one place on which every area has its true
 * size. Europe's grid for statistics uses it (EPSG:3035).
 *
 * @param longitude the place in the middle, in degrees.
 * @param latitude the same, from -90 to 90.
 * @param ellipsoid the shape of the earth that longitudes and latitudes refer to.
 */
public class LambertAzimuthal(
    public val longitude: Double,
    public val latitude: Double,
    private val falseEasting: Double = 0.0,
    private val falseNorthing: Double = 0.0,
    override val name: String = "Lambert azimuthal equal area",
    private val ellipsoid: Ellipsoid = Ellipsoid.WGS84,
) : Projection {
    private val middleSine: Double
    private val middleCosine: Double

    /** Radius of a ball with the same surface as the earth. */
    private val radius: Double = ellipsoid.semiMajorAxis * sqrt((1.0 - ellipsoid.e2) * ellipsoid.authalicPole / 2.0)

    /** Makes the scale in the middle the same in all directions. */
    private val stretch: Double

    init {
        require(abs(latitude) <= 90.0) { "No such latitude: $latitude" }
        val isPole = abs(latitude) == 90.0
        middleSine = authalicSine(latitude)
        middleCosine = if (isPole) 0.0 else sqrt(1.0 - middleSine * middleSine)
        stretch = if (isPole) 1.0 else ellipsoid.semiMajorAxis * ellipsoid.parallelRadius(latitude) / (radius * middleCosine)
    }

    private val edge = 2.0 * radius * sqrt(1.0 - NEAREST / 2.0)
    override val area: Bounds = Bounds(longitude - 180.0, -90.0, longitude + 180.0, 90.0)
    override val bounds: Bounds = Bounds(
        falseEasting - edge * stretch, falseNorthing - edge / stretch,
        falseEasting + edge * stretch, falseNorthing + edge / stretch,
    )

    private fun authalicSine(latitude: Double): Double =
        (ellipsoid.authalic(sin(latitude * DEGREES_TO_RADIANS)) / ellipsoid.authalicPole).coerceIn(-1.0, 1.0)

    /** The other side of the earth, near the edge of the disc, becomes `NaN, NaN`. */
    override fun forward(source: DoubleArray, sourceOffset: Int, target: DoubleArray, targetOffset: Int, count: Int) {
        for (i in 0 until count) {
            val difference = (source[2 * (sourceOffset + i)] - longitude) * DEGREES_TO_RADIANS
            val place = source[2 * (sourceOffset + i) + 1]
            val at = 2 * (targetOffset + i)
            val sine = authalicSine(place)
            val cosine = sqrt(1.0 - sine * sine)
            val across = cosine * cos(difference)
            val near = 1.0 + middleSine * sine + middleCosine * across
            if (abs(place) <= 90.0 && near >= NEAREST) {
                val size = radius * sqrt(2.0 / near)
                target[at] = falseEasting + size * stretch * cosine * sin(difference)
                target[at + 1] = falseNorthing + size / stretch * (middleCosine * sine - middleSine * across)
            } else {
                target[at] = Double.NaN
                target[at + 1] = Double.NaN
            }
        }
    }

    /** Beside the disc there is no place, and the result is `NaN, NaN`. */
    override fun inverse(source: DoubleArray, sourceOffset: Int, target: DoubleArray, targetOffset: Int, count: Int) {
        for (i in 0 until count) {
            val x = (source[2 * (sourceOffset + i)] - falseEasting) / stretch
            val y = (source[2 * (sourceOffset + i) + 1] - falseNorthing) * stretch
            val at = 2 * (targetOffset + i)
            val distance = hypot(x, y)
            val half = distance / (2.0 * radius)
            if (half > 1.0) {
                target[at] = Double.NaN
                target[at + 1] = Double.NaN
                continue
            }
            // Sine divided by the distance, which also works in the middle.
            val sine = sqrt(1.0 - half * half) / radius
            val cosine = 1.0 - 2.0 * half * half
            val q = (cosine * middleSine + y * sine * middleCosine) * ellipsoid.authalicPole
            target[at] = normalizeLongitude(
                normalizeLongitude(longitude) + atan2(x * sine, middleCosine * cosine - y * middleSine * sine) * RADIANS_TO_DEGREES,
            )
            target[at + 1] = asin(ellipsoid.sineOfLatitude(q).coerceIn(-1.0, 1.0)) * RADIANS_TO_DEGREES
        }
    }

    private companion object {
        /** Leaves out about 20 degrees around the opposite side of the earth, which would be torn apart. */
        const val NEAREST = 0.06
    }
}
