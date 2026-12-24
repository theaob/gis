package aob.gis.raster

import kotlin.math.max

/**
 * The straight way of light or radio waves from the start of a [TerrainProfile] to its end, and what
 * is in between. Make one with [TerrainProfile.lineOfSight].
 */
public class LineOfSight internal constructor(
    private val profile: TerrainProfile,
    observerHeight: Double,
    targetHeight: Double,
    refraction: Refraction,
) {
    private val drop = refraction.drop
    private val eye = profile.heights.first() + observerHeight
    private val slope: Double

    /** Whether the target can be seen. */
    public val sight: Sight

    /** Metres above the ground that something at the end of the line needs to be seen, over the known heights. */
    public val neededHeight: Double

    /**
     * The place between both ends where the line comes closest to the ground, or cuts deepest into it,
     * as a number in the profile. -1 if there is none with a known height.
     */
    public val narrowest: Int

    /** Metres of air below the line at [narrowest]. Below zero, the ground is in the way. */
    public val clearance: Double

    /** Whether the ground at each place of the profile can be seen. */
    public val ground: List<Sight>

    init {
        val distances = profile.distances
        val heights = profile.heights
        val last = heights.lastIndex
        val length = profile.length
        val target = heights[last] + targetHeight
        slope = if (length > 0) (target - eye) / length - length * drop else 0.0

        var steepest = Double.NEGATIVE_INFINITY
        var hasGap = false
        var closest = -1
        var least = Double.POSITIVE_INFINITY
        var needed = 0.0
        ground = List(heights.size) { i ->
            val distance = distances[i]
            val height = heights[i]
            if (height.isNaN()) {
                hasGap = true
                return@List Sight.UNKNOWN
            }
            if (distance == 0.0) return@List Sight.VISIBLE
            // What a level line needs to reach over everything before this place.
            needed = max(0.0, eye + steepest * distance + distance * distance * drop - height)
            steepest = max(steepest, (height - eye) / distance - distance * drop)
            val air = lineHeight(i) - height
            if (i < last && air < least) {
                least = air
                closest = i
            }
            if (needed > SAME_HEIGHT) Sight.HIDDEN else if (hasGap) Sight.UNKNOWN else Sight.VISIBLE
        }
        neededHeight = if (needed > SAME_HEIGHT) needed else 0.0
        narrowest = closest
        clearance = least
        sight = if (neededHeight > targetHeight + SAME_HEIGHT) Sight.HIDDEN else if (hasGap) Sight.UNKNOWN else Sight.VISIBLE
    }

    /**
     * Metres above sea level of the line at a place of the profile. The line is straight, but the
     * sea bends away below it, so in the middle the line is lower than halfway between both ends.
     */
    public fun lineHeight(index: Int): Double {
        val distance = profile.distances[index]
        return eye + slope * distance + distance * distance * drop
    }
}
