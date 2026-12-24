package aob.gis.projection

import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Turns longitudes and latitudes of one datum into those of another one.
 *
 * The same place has other numbers in another datum, up to several hundred metres apart. This is the usual way
 * to go from one to the other, with three to seven parameters (Helmert's transformation, and that of
 * Molodensky and Badekas with a [pivot]). They are averages for a region, so a shift is only
 * accurate to a few decimetres or metres, which its source tells.
 *
 * Heights are taken as zero, which changes the result by less than a millimetre in most cases.
 *
 * @param from the ellipsoid of the first datum.
 * @param to that of the second one.
 * @param translation metres along the axes X, Y and Z, from the middle of the earth.
 * @param rotation around these axes in arc seconds, in the position vector convention. The coordinate frame
 *   convention has the opposite signs.
 * @param scale how much larger the second datum is, in parts per million.
 * @param pivot the point that the rotation and the scale leave in place, in metres.
 */
public class DatumShift(
    private val from: Ellipsoid,
    private val to: Ellipsoid,
    translation: DoubleArray,
    rotation: DoubleArray = DoubleArray(3),
    scale: Double = 0.0,
    pivot: DoubleArray = DoubleArray(3),
) {
    init {
        require(translation.size == 3 && rotation.size == 3 && pivot.size == 3) { "A shift needs three axes" }
    }

    private val rx = rotation[0] / 3600.0 * DEGREES_TO_RADIANS
    private val ry = rotation[1] / 3600.0 * DEGREES_TO_RADIANS
    private val rz = rotation[2] / 3600.0 * DEGREES_TO_RADIANS
    private val growth = 1.0 + scale * 1e-6
    private val px = pivot[0]
    private val py = pivot[1]
    private val pz = pivot[2]
    private val tx = translation[0] + px
    private val ty = translation[1] + py
    private val tz = translation[2] + pz

    /**
     * True if both datums are the same for a map, so that nothing needs to be done. The ellipsoid of ETRS89 and
     * NAD83 is 0.1 mm smaller at the poles than that of WGS 84, which doesn't count.
     */
    public val isNothing: Boolean =
        from.semiMajorAxis == to.semiMajorAxis && abs(from.flattening - to.flattening) < 1e-10 && translation.all { it == 0.0 } && rotation.all { it == 0.0 } && scale == 0.0

    /** Shifts [count] points. The arrays are those of [Projection.forward], and can be the same one. */
    public fun forward(source: DoubleArray, sourceOffset: Int, target: DoubleArray, targetOffset: Int, count: Int) {
        for (i in 0 until count) {
            earthPoint(from, source, sourceOffset + i) { x0, y0, z0 ->
                val x = x0 - px
                val y = y0 - py
                val z = z0 - pz
                place(
                    to,
                    growth * (x - rz * y + ry * z) + tx,
                    growth * (rz * x + y - rx * z) + ty,
                    growth * (-ry * x + rx * y + z) + tz,
                    target, targetOffset + i,
                )
            }
        }
    }

    /**
     * The way back, from the second datum to the first one. Like in other programs, large rotations are not undone
     * exactly: going there and back can move a point by some millimetres.
     */
    public fun inverse(source: DoubleArray, sourceOffset: Int, target: DoubleArray, targetOffset: Int, count: Int) {
        for (i in 0 until count) {
            earthPoint(to, source, sourceOffset + i) { x0, y0, z0 ->
                val x = (x0 - tx) / growth
                val y = (y0 - ty) / growth
                val z = (z0 - tz) / growth
                place(
                    from,
                    x + rz * y - ry * z + px,
                    -rz * x + y + rx * z + py,
                    ry * x - rx * y + z + pz,
                    target, targetOffset + i,
                )
            }
        }
    }

    /** Metres from the middle of the earth, for a place at height 0. */
    private inline fun earthPoint(earth: Ellipsoid, places: DoubleArray, at: Int, result: (Double, Double, Double) -> Unit) {
        val longitude = places[2 * at] * DEGREES_TO_RADIANS
        val latitude = places[2 * at + 1] * DEGREES_TO_RADIANS
        val sine = sin(latitude)
        val radius = earth.semiMajorAxis / sqrt(1.0 - earth.e2 * sine * sine)
        val across = radius * cos(latitude)
        result(across * cos(longitude), across * sin(longitude), radius * (1.0 - earth.e2) * sine)
    }

    /** The other way round, for a place near the ground. */
    private fun place(earth: Ellipsoid, x: Double, y: Double, z: Double, target: DoubleArray, at: Int) {
        val across = hypot(x, y)
        // Bowring's method. Each round makes the error many thousand times smaller.
        val flat = 1.0 - earth.flattening
        val poleRadius = earth.semiMajorAxis * flat
        val second = earth.e2 / (flat * flat)
        var sine = z
        var cosine = across * flat
        var latitude = 0.0
        for (round in 0 until 4) {
            val length = hypot(sine, cosine)
            sine /= length
            cosine /= length
            val up = z + second * poleRadius * sine * sine * sine
            val out = across - earth.e2 * earth.semiMajorAxis * cosine * cosine * cosine
            val next = atan2(up, out)
            val isDone = abs(next - latitude) < 1e-15
            latitude = next
            if (isDone) break
            sine = flat * sin(latitude)
            cosine = cos(latitude)
        }
        target[2 * at] = atan2(y, x) * RADIANS_TO_DEGREES
        target[2 * at + 1] = latitude * RADIANS_TO_DEGREES
    }
}
