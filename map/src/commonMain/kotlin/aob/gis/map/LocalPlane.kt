package aob.gis.map

import kotlin.math.PI
import kotlin.math.atan
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

/**
 * A flat sheet that touches the earth at one place, with north up. Angles are right everywhere on
 * it, and distances are right near the middle, so what is drawn on it has the same form on the
 * ground wherever it is, also at the poles. It doesn't depend on the projection of the map.
 *
 * Its `x, y` are pixels to the right and down from the middle.
 *
 * @param metresPerPixel metres on the ground for each pixel in the middle.
 */
public class LocalPlane(
    public val longitude: Double,
    public val latitude: Double,
    public val metresPerPixel: Double,
) {
    private val sinMiddle = sin(latitude * PI / 180)
    private val cosMiddle = cos(latitude * PI / 180)
    private val diameter = 2 * EARTH_RADIUS / metresPerPixel

    /** Turns `longitude, latitude` pairs into `x, y` pairs. */
    public fun toPixels(places: DoubleArray): DoubleArray {
        val result = DoubleArray(places.size)
        for (i in 0 until places.size / 2) {
            val turn = (places[2 * i] - longitude) * PI / 180
            val sinY = sin(places[2 * i + 1] * PI / 180)
            val cosY = cos(places[2 * i + 1] * PI / 180)
            // The other side of the earth is infinitely far away. This keeps it finite.
            val part = maxOf(1 + sinMiddle * sinY + cosMiddle * cosY * cos(turn), 1e-9)
            result[2 * i] = diameter * cosY * sin(turn) / part
            result[2 * i + 1] = -diameter * (cosMiddle * sinY - sinMiddle * cosY * cos(turn)) / part
        }
        return result
    }

    /** Turns `x, y` pairs into `longitude, latitude` pairs. */
    public fun toPlaces(pixels: DoubleArray): DoubleArray {
        val result = DoubleArray(pixels.size)
        for (i in 0 until pixels.size / 2) {
            val x = pixels[2 * i]
            val y = -pixels[2 * i + 1]
            val distance = hypot(x, y)
            val angle = 2 * atan(distance / diameter)
            val sinAngle = if (distance == 0.0) 0.0 else sin(angle) / distance
            val cosAngle = cos(angle)
            // Towards the meridian of the middle, east of it, and along the axis of the earth.
            val ahead = cosAngle * cosMiddle - y * sinAngle * sinMiddle
            val east = x * sinAngle
            val up = cosAngle * sinMiddle + y * sinAngle * cosMiddle
            val place = longitude + atan2(east, ahead) * 180 / PI
            result[2 * i] = if (place > 180) place - 360 else if (place < -180) place + 360 else place
            result[2 * i + 1] = atan2(up, hypot(ahead, east)) * 180 / PI
        }
        return result
    }

    private companion object {
        const val EARTH_RADIUS = 6_371_008.8
    }
}
