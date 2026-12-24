package aob.gis.map

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * An area of the screen, in pixels from the top left, for [MapScene.itemsIn]. It belongs to the screen and
 * not to the map, so it means the same in every projection and on the globe: what the user sees inside it.
 */
public sealed class ScreenArea(
    internal val left: Float,
    internal val top: Float,
    internal val right: Float,
    internal val bottom: Float,
) {
    /** Corners of the outline as `x, y` pairs. The last one is joined to the first. */
    internal abstract val outline: FloatArray

    /** True for a pixel inside, given that it is inside the box around the area. */
    protected abstract fun hasInside(x: Float, y: Float): Boolean

    public fun contains(x: Float, y: Float): Boolean =
        x >= left && x <= right && y >= top && y <= bottom && hasInside(x, y)
}

/** A rectangle between two opposite corners, in any order. */
public class ScreenBox(x1: Float, y1: Float, x2: Float, y2: Float) :
    ScreenArea(minOf(x1, x2), minOf(y1, y2), maxOf(x1, x2), maxOf(y1, y2)) {
    override val outline: FloatArray get() = floatArrayOf(left, top, right, top, right, bottom, left, bottom)

    override fun hasInside(x: Float, y: Float): Boolean = true
}

public class ScreenCircle(public val centerX: Float, public val centerY: Float, public val radius: Float) :
    ScreenArea(centerX - radius, centerY - radius, centerX + radius, centerY + radius) {
    override val outline: FloatArray
        get() {
            // Sides so short that nobody sees them.
            val sides = (radius / 2).toInt().coerceIn(24, 180)
            return FloatArray(2 * sides) {
                val angle = 2 * PI * (it / 2) / sides
                if (it % 2 == 0) centerX + radius * cos(angle).toFloat() else centerY + radius * sin(angle).toFloat()
            }
        }

    override fun hasInside(x: Float, y: Float): Boolean {
        val across = x - centerX
        val down = y - centerY
        return across * across + down * down <= radius * radius
    }
}

/**
 * An area with straight sides. Where the outline crosses itself, a place is inside if a line from there to far
 * away crosses it an odd number of times.
 *
 * @param points the corners as `x, y` pairs, without the first one again at the end.
 */
public class ScreenPolygon(private val points: FloatArray) :
    ScreenArea(lowest(points, 0), lowest(points, 1), highest(points, 0), highest(points, 1)) {
    init {
        require(points.size >= 6 && points.size % 2 == 0) { "A polygon needs at least three corners" }
    }

    override val outline: FloatArray get() = points

    // The area is cut into rows, and only the sides that reach into a row are looked at for a place there.
    private val rowsPerPixel = ROWS / maxOf(bottom - top, 1f)

    /** Where the sides of each row begin in [rowSides], and the end of the last row. */
    private val rowStarts = IntArray(ROWS + 1)
    private val rowSides: IntArray

    init {
        forEachRow { row, _ -> rowStarts[row + 1]++ }
        for (row in 0 until ROWS) rowStarts[row + 1] += rowStarts[row]
        rowSides = IntArray(rowStarts[ROWS])
        val next = rowStarts.copyOf()
        forEachRow { row, side -> rowSides[next[row]++] = side }
    }

    /** Calls [action] with each row that a side reaches into. A side has the number of the corner it starts at. */
    private inline fun forEachRow(action: (row: Int, side: Int) -> Unit) {
        for (side in 0 until points.size / 2) {
            val from = points[2 * side + 1]
            val to = points[(2 * side + 3) % points.size]
            for (row in rowOf(minOf(from, to))..rowOf(maxOf(from, to))) action(row, side)
        }
    }

    private fun rowOf(y: Float): Int = ((y - top) * rowsPerPixel).toInt().coerceIn(0, ROWS - 1)

    override fun hasInside(x: Float, y: Float): Boolean {
        val row = rowOf(y)
        var isInside = false
        for (i in rowStarts[row] until rowStarts[row + 1]) {
            val from = 2 * rowSides[i]
            val to = if (from + 2 == points.size) 0 else from + 2
            val fromY = points[from + 1]
            val toY = points[to + 1]
            if ((toY > y) != (fromY > y) && x < (points[from] - points[to]) * (y - toY) / (fromY - toY) + points[to]) {
                isInside = !isInside
            }
        }
        return isInside
    }

    private companion object {
        const val ROWS = 64

        fun lowest(points: FloatArray, axis: Int): Float {
            var result = Float.POSITIVE_INFINITY
            for (i in axis until points.size step 2) result = minOf(result, points[i])
            return result
        }

        fun highest(points: FloatArray, axis: Int): Float {
            var result = Float.NEGATIVE_INFINITY
            for (i in axis until points.size step 2) result = maxOf(result, points[i])
            return result
        }
    }
}
