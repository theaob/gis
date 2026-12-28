package aob.gis.projection

import aob.gis.geometry.Bounds
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tan

/**
 * The azimuthal equidistant projection on WGS 84. Seen from the place in its middle, every distance
 * and every direction on the map is true, so a range ring around it is an exact circle.
 *
 * It shows everything up to [MAX_DISTANCE] from there. The rest, around the opposite side of the
 * earth, would be torn apart.
 *
 * @param longitude the place in the middle, in degrees.
 * @param latitude the same, from -90 to 90.
 */
public class AzimuthalEquidistant(public val longitude: Double, public val latitude: Double) : Projection {
    init {
        require(longitude.isFinite() && abs(latitude) <= 90.0) { "No such place: $longitude, $latitude" }
    }

    // Vincenty's method, as in Geodesic, with everything that depends on the middle worked out once.
    private val tangent = (1.0 - Wgs84.F) * tan(latitude * DEGREES_TO_RADIANS)
    private val cosine = 1.0 / sqrt(1.0 + tangent * tangent)
    private val sine = tangent * cosine

    override val name: String =
        "Azimuthal equidistant ${latitudeText(latitude, 2)} ${longitudeText(normalizeLongitude(longitude), 2)}"
    override val bounds: Bounds = Bounds(-MAX_DISTANCE, -MAX_DISTANCE, MAX_DISTANCE, MAX_DISTANCE)
    override val area: Bounds = Bounds(longitude - 180.0, -90.0, longitude + 180.0, 90.0)

    override fun forward(
        source: DoubleArray,
        sourceOffset: Int,
        target: DoubleArray,
        targetOffset: Int,
        count: Int,
    ) {
        for (i in 0 until count) {
            val at = 2 * (targetOffset + i)
            Geodesic.offset(
                sine, cosine, source[2 * (sourceOffset + i)] - longitude, source[2 * (sourceOffset + i) + 1],
                MAX_DISTANCE, target, at,
            )
            val x = target[at]
            val y = target[at + 1]
            if (!(x * x + y * y <= MAX_DISTANCE * MAX_DISTANCE)) {
                target[at] = Double.NaN
                target[at + 1] = Double.NaN
            }
        }
    }

    /** Further away than the opposite side of the earth there is no place, and the result is `NaN, NaN`. */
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
            val at = targetOffset + i
            val distance = hypot(x, y)
            if (distance <= OPPOSITE) {
                Geodesic.destination(longitude, latitude, atan2(x, y) * RADIANS_TO_DEGREES, distance, target, at)
            } else {
                target[2 * at] = Double.NaN
                target[2 * at + 1] = Double.NaN
            }
        }
    }

    public companion object {
        /** Metres from the middle to the edge of the map. */
        public const val MAX_DISTANCE: Double = 15_000_000.0

        /** No two places are further apart than half a meridian. */
        private const val OPPOSITE = 20_003_931.0
    }
}
