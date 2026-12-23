package aob.gis.map

/**
 * Draws an arrow from every moving item in its direction of travel, the direction of movement of
 * MIL-STD-2525D. Set it as [MapScene.headings] to turn it on.
 *
 * The arrow has the colour of its item and starts behind its symbol. It follows the course on the
 * map, whatever the projection. Items that stand still and items in a group have none.
 *
 * All sizes are pixels, and shrink with the icons.
 *
 * @param lengthPixels how far the arrow reaches out of the symbol.
 * @param headPixels length of the arrowhead, or 0 for a plain line.
 */
public class HeadingLines(
    public val lengthPixels: Float = 22f,
    public val widthPixels: Float = 1.5f,
    public val headPixels: Float = 7f,
) {
    init {
        require(lengthPixels > 0f && widthPixels > 0f && headPixels >= 0f) { "The sizes must be positive" }
    }

    internal companion object {
        /** Half the width of an arrowhead, as a share of its length. */
        const val HEAD_SLOPE = 0.45f
    }
}
