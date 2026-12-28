package aob.gis.projection

import aob.gis.geometry.Bounds
import aob.gis.math.fastCos
import aob.gis.math.fastSin
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * The gnomonic projection on WGS 84, for planning long ways across an ocean. Every great circle is a
 * straight line on it, so a line drawn with a ruler is the shortest way. Directions and distances are only
 * true in the middle. For a course to steer, take the way to a [Mercator] chart.
 *
 * It is the earth seen from its centre, on a flat sheet that touches the ground in the middle of the
 * map. As the earth is a little flattened, the exact shortest way, as from [Geodesic], can lie up to 6 km
 * beside the straight line on a way of 8,700 km.
 *
 * It shows everything up to about [MAX_ANGLE] degrees from the middle. Further out the map grows without end.
 *
 * @param longitude the place in the middle, in degrees.
 * @param latitude the same, from -90 to 90.
 */
public class Gnomonic(public val longitude: Double, public val latitude: Double) : Projection {
    init {
        require(longitude.isFinite() && abs(latitude) <= 90.0) { "No such place: $longitude, $latitude" }
    }

    private val sine = sin(latitude * DEGREES_TO_RADIANS)
    private val cosine = cos(latitude * DEGREES_TO_RADIANS)

    // All lengths are in units of the radius of the equator, and seen from the centre of the earth.
    /** From the centre straight up to the sheet. */
    private val height = sqrt(1.0 - Wgs84.E2 * sine * sine)

    /** How far north of that point the middle of the map lies on the sheet. */
    private val north = -Wgs84.E2 * sine * cosine / height

    override val name: String =
        "Gnomonic ${latitudeText(latitude, 2)} ${longitudeText(normalizeLongitude(longitude), 2)}"
    override val bounds: Bounds = Bounds(-RADIUS, -RADIUS, RADIUS, RADIUS)
    override val area: Bounds = Bounds(longitude - 180.0, -90.0, longitude + 180.0, 90.0)

    override fun forward(source: DoubleArray, sourceOffset: Int, target: DoubleArray, targetOffset: Int, count: Int) {
        for (i in 0 until count) {
            val east = (source[2 * (sourceOffset + i)] - longitude) * DEGREES_TO_RADIANS
            val place = source[2 * (sourceOffset + i) + 1]
            val at = 2 * (targetOffset + i)
            // The direction from the centre of the earth. Its length doesn't matter.
            val up = (1.0 - Wgs84.E2) * fastSin(place * DEGREES_TO_RADIANS)
            val out = fastCos(place * DEGREES_TO_RADIANS)
            val across = out * fastCos(east)
            val towards = cosine * across + sine * up
            val x = Wgs84.A * height * out * fastSin(east) / towards
            val y = Wgs84.A * (height * (cosine * up - sine * across) / towards - north)
            if (abs(place) <= 90.0 && towards > 0.0 && x * x + y * y <= RADIUS * RADIUS) {
                target[at] = x
                target[at + 1] = y
            } else {
                target[at] = Double.NaN
                target[at + 1] = Double.NaN
            }
        }
    }

    override fun inverse(source: DoubleArray, sourceOffset: Int, target: DoubleArray, targetOffset: Int, count: Int) {
        for (i in 0 until count) {
            val x = source[2 * (sourceOffset + i)] / Wgs84.A
            val y = source[2 * (sourceOffset + i) + 1] / Wgs84.A + north
            val at = 2 * (targetOffset + i)
            val across = height * cosine - y * sine
            target[at] = normalizeLongitude(longitude + atan2(x, across) * RADIANS_TO_DEGREES)
            target[at + 1] = atan2(height * sine + y * cosine, (1.0 - Wgs84.E2) * hypot(x, across)) * RADIANS_TO_DEGREES
        }
    }

    public companion object {
        /** How far the map reaches from its middle, in degrees along the ground. */
        public const val MAX_ANGLE: Double = 60.0

        /** Metres on the map from the middle to the edge: the tangent of [MAX_ANGLE]. */
        private const val RADIUS = 1.7320508075688772 * Wgs84.A
    }
}
