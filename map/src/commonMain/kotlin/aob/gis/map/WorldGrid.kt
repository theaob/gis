package aob.gis.map

import aob.gis.projection.Projection

/**
 * Turns projected metres into 32-bit whole numbers for the graphics card.
 *
 * Graphics cards work best with 32-bit numbers. A 32-bit float is only accurate to a few metres on
 * a world map, which makes items shake when zoomed in. A 32-bit whole number is accurate to about
 * 1 cm everywhere. Subtracting two of them is exact, and in a projection that wraps around, the
 * overflow of the subtraction picks the nearest copy of the world.
 */
internal class WorldGrid(
    projection: Projection,
    /** True if the result is bent around a ball, so that long lines and large areas need more points. */
    val isGlobe: Boolean = false,
) {
    private val originX = (projection.bounds.minX + projection.bounds.maxX) / 2
    private val originY = (projection.bounds.minY + projection.bounds.maxY) / 2

    val unitsPerMetre: Double = if (projection.wrapsAround) {
        RANGE / projection.bounds.width
    } else {
        // Room to spare, so that no difference between two points in the bounds can overflow.
        RANGE / (2.1 * maxOf(projection.bounds.width, projection.bounds.height))
    }

    fun toUnitsX(x: Double): Double = (x - originX) * unitsPerMetre
    fun toUnitsY(y: Double): Double = (y - originY) * unitsPerMetre
    fun toMetresX(units: Double): Double = units / unitsPerMetre + originX
    fun toMetresY(units: Double): Double = units / unitsPerMetre + originY

    companion object {
        /** Number of grid units around the world, in a projection that wraps around. */
        const val RANGE = 4294967296.0

        /** Rounds to a whole number and lets it overflow, which is how the world wraps around. */
        fun wrap(units: Double): Int = kotlin.math.floor(units + 0.5).toLong().toInt()
    }
}
