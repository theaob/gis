package aob.gis.geometry

/** An axis-aligned box. The empty box has `minX > maxX` and contains nothing. */
public data class Bounds(
    val minX: Double,
    val minY: Double,
    val maxX: Double,
    val maxY: Double,
) {
    public val width: Double get() = maxX - minX
    public val height: Double get() = maxY - minY
    public val isEmpty: Boolean get() = !(minX <= maxX && minY <= maxY)

    public fun contains(x: Double, y: Double): Boolean = x in minX..maxX && y in minY..maxY

    public companion object {
        public val EMPTY: Bounds = Bounds(
            Double.POSITIVE_INFINITY,
            Double.POSITIVE_INFINITY,
            Double.NEGATIVE_INFINITY,
            Double.NEGATIVE_INFINITY,
        )
    }
}
