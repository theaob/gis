package aob.gis.raster

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin
import kotlin.math.tan

/**
 * Where an antenna on the ground can look, before the land gets in the way. Use it with
 * [Viewshed.within].
 *
 * A rotating antenna covers the whole circle, one turn after the other, so it needs only the
 * [lowest] and [highest] angle. A fixed one covers the sector around its [bearing]. An antenna that
 * swings from side to side is a fixed one with the width of the swing.
 *
 * @param bearing the middle of the beam in degrees, clockwise from north.
 * @param width degrees from side to side, up to 360 for the whole circle.
 * @param lowest degrees above the horizontal where the beam begins. Below zero is downwards, and -90
 *   is no limit.
 * @param highest degrees above the horizontal where the beam ends. 90 is no limit. With less, there is
 *   a cone above the antenna that it can't see.
 */
public data class AntennaBeam(
    public val bearing: Double = 0.0,
    public val width: Double = 360.0,
    public val lowest: Double = -90.0,
    public val highest: Double = 90.0,
) {
    init {
        require(bearing.isFinite()) { "A bearing must be a number, but was $bearing" }
        require(width > 0 && width <= 360) { "A beam must be up to 360 degrees wide, but was $width" }
        require(lowest >= -90 && lowest < highest && highest <= 90) {
            "A beam must go up from its lowest to its highest angle, between -90 and 90 degrees, but was $lowest to $highest"
        }
    }

    private val east = sin(bearing * PI / 180)
    private val north = cos(bearing * PI / 180)

    /** A little less, so that rounding doesn't take away the edge. */
    private val narrowest = cos(width * PI / 360) - 1e-9

    /** Metres that the lower and the upper edge rise with each metre of distance, or null without a limit. */
    internal val lowSlope: Double? = if (lowest > -90) tan(lowest * PI / 180) else null
    internal val highSlope: Double? = if (highest < 90) tan(highest * PI / 180) else null

    /** Whether a place lies between the sides of the beam. @param x to the east of the antenna, and [y] to the north. */
    internal fun covers(x: Int, y: Int): Boolean =
        width == 360.0 || x * east + y * north >= hypot(x.toDouble(), y.toDouble()) * narrowest

    public companion object {
        /** An antenna that turns all the way round. */
        public fun rotating(lowest: Double = -90.0, highest: Double = 90.0): AntennaBeam =
            AntennaBeam(lowest = lowest, highest = highest)

        /** An antenna that always looks the same way. */
        public fun fixed(bearing: Double, width: Double, lowest: Double = -90.0, highest: Double = 90.0): AntennaBeam =
            AntennaBeam(bearing, width, lowest, highest)
    }
}
