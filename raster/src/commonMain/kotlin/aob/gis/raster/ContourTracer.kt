package aob.gis.raster

import kotlin.math.floor

/**
 * A line on which the land has the same height.
 *
 * @param height metres above sea level.
 * @param points `longitude, latitude` pairs, with the higher land on the right. A line that comes back to
 *   its start ends with the same point again.
 */
public class ContourLine(public val height: Double, public val points: DoubleArray) {
    /** True if the line runs around a hill or a hollow. False if it ends at the edge of the known land. */
    public val isClosed: Boolean
        get() = points[0] == points[points.size - 2] && points[1] == points[points.size - 1]
}

/** Turns a place in the grid into the two numbers of a point, which it writes to `target[at]` and the one after. */
internal fun interface PlaceWriter {
    fun write(x: Double, y: Double, target: DoubleArray, at: Int)
}

/**
 * Finds contour lines in a grid of heights with the marching squares method, and joins their pieces.
 *
 * @param heights row by row from the north west, NaN where the height is not known.
 */
internal class ContourTracer(
    private val heights: FloatArray, private val width: Int, private val height: Int, private val slices: Slices? = null,
) {
    /**
     * Where a line goes on from each edge between two heights, or -1. Edge `2 * i` goes from height `i` to
     * the east, and `2 * i + 1` to the south. A line crosses it once, because higher land is always on the same side.
     */
    private val next = IntArray(heights.size * 2) { -1 }
    private val hasBefore = BooleanArray(heights.size * 2)

    /** The edges where a piece of the current level starts. */
    private var starts = IntArray(256)
    private var startCount = 0

    /** The current line, as `x, y` in the grid. */
    private var line = DoubleArray(512)
    private var size = 0
    private var isKept = BooleanArray(256)
    private var stack = IntArray(64)

    suspend fun trace(interval: Double, places: PlaceWriter): List<ContourLine> {
        val lines = ArrayList<ContourLine>()
        val byLevel = squaresByLevel(interval) ?: return lines
        for (index in 0 until byLevel.count) {
            val level = (byLevel.first + index) * interval
            startCount = 0
            for (i in byLevel.starts[index] until byLevel.starts[index + 1]) addPieces(byLevel.squares[i], level)
            // Lines with two ends first. What is left are rings.
            for (i in 0 until startCount) if (!hasBefore[starts[i]]) follow(starts[i], level, places, lines)
            for (i in 0 until startCount) {
                if (next[starts[i]] < 0) continue
                follow(starts[i], level, places, lines)
                slices?.pause()
            }
            slices?.pause()
        }
        return lines
    }

    private class Levels(val first: Long, val count: Int, val starts: IntArray, val squares: IntArray)

    /** Sorts the squares between four heights by the levels that cross them. */
    private suspend fun squaresByLevel(interval: Double): Levels? {
        var lowest = Float.POSITIVE_INFINITY
        var highest = Float.NEGATIVE_INFINITY
        for (value in heights) {
            if (value < lowest) lowest = value
            if (value > highest) highest = value
        }
        if (!(lowest < highest)) return null
        val first = floor(lowest / interval).toLong() + 1
        val count = (floor(highest / interval).toLong() - first + 1).toInt()
        if (count <= 0) return null
        val starts = IntArray(count + 1)
        forEachCrossing(interval, first) { _, level -> starts[level + 1]++ }
        for (i in 0 until count) starts[i + 1] += starts[i]
        val squares = IntArray(starts[count])
        val at = starts.copyOf()
        forEachCrossing(interval, first) { square, level -> squares[at[level]++] = square }
        return Levels(first, count, starts, squares)
    }

    private suspend inline fun forEachCrossing(interval: Double, first: Long, action: (square: Int, level: Int) -> Unit) {
        for (y in 0 until height - 1) {
            if (y % ROWS_AT_ONCE == 0) slices?.pause()
            for (x in 0 until width - 1) {
                val at = y * width + x
                val a = heights[at]
                val b = heights[at + 1]
                val c = heights[at + width]
                val d = heights[at + width + 1]
                // Unknown heights make these NaN too.
                val low = minOf(minOf(a, b), minOf(c, d))
                val high = maxOf(maxOf(a, b), maxOf(c, d))
                if (!(low < high)) continue
                // A height that is exactly on a level counts as above it.
                val from = floor(low / interval).toLong() + 1
                val to = floor(high / interval).toLong()
                for (level in from..to) action(at, (level - first).toInt())
            }
        }
    }

    /** Adds the one or two pieces of a level in a square. Its corners and edges count clockwise from the north west. */
    private fun addPieces(square: Int, level: Double) {
        val corners = (if (heights[square] >= level) 1 else 0) or
            (if (heights[square + 1] >= level) 2 else 0) or
            (if (heights[square + width + 1] >= level) 4 else 0) or
            (if (heights[square + width] >= level) 8 else 0)
        if (corners == 0b0101 || corners == 0b1010) {
            // Two opposite corners are high. The middle tells if they are joined.
            val middle = (heights[square].toDouble() + heights[square + 1] + heights[square + width] + heights[square + width + 1]) / 4
            val way = if (middle >= level) 1 else 3
            for (edge in 0..3) if (goesDown(corners, edge)) addPiece(square, edge, edge + way and 3)
            return
        }
        var down = 0
        var up = 0
        for (edge in 0..3) {
            if (goesDown(corners, edge)) down = edge
            if (goesDown(corners xor 0b1111, edge)) up = edge
        }
        addPiece(square, down, up)
    }

    /** True if the corner before an edge is above the level, and the one after it below. */
    private fun goesDown(corners: Int, edge: Int) = corners shr edge and 1 == 1 && corners shr (edge + 1 and 3) and 1 == 0

    private fun addPiece(square: Int, from: Int, to: Int) {
        val start = edge(square, from)
        val end = edge(square, to)
        next[start] = end
        hasBefore[end] = true
        if (startCount == starts.size) starts = starts.copyOf(startCount * 2)
        starts[startCount++] = start
    }

    private fun edge(square: Int, side: Int): Int = when (side) {
        0 -> 2 * square
        1 -> 2 * (square + 1) + 1
        2 -> 2 * (square + width)
        else -> 2 * square + 1
    }

    /** Takes a line out of [next] and adds it to [lines]. */
    private fun follow(start: Int, level: Double, places: PlaceWriter, lines: ArrayList<ContourLine>) {
        size = 0
        var edge = start
        while (edge >= 0) {
            addPoint(edge, level)
            val following = next[edge]
            next[edge] = -1
            hasBefore[edge] = false
            edge = following
        }
        // Around a single height that is exactly on the level, all points are the same.
        if (size < 2) return
        val kept = simplify()
        val points = DoubleArray(kept * 2)
        var at = 0
        for (i in 0 until size) {
            if (!isKept[i]) continue
            places.write(line[2 * i], line[2 * i + 1], points, at)
            at += 2
        }
        lines += ContourLine(level, points)
    }

    private fun addPoint(edge: Int, level: Double) {
        val from = edge / 2
        val isDown = edge and 1 == 1
        val a = heights[from]
        val b = heights[if (isDown) from + width else from + 1]
        val share = (level - a) / (b.toDouble() - a)
        val x = from % width + if (isDown) 0.0 else share
        val y = from / width + if (isDown) share else 0.0
        if (size > 0 && line[2 * size - 2] == x && line[2 * size - 1] == y) return
        if (2 * size + 2 > line.size) line = line.copyOf(line.size * 2)
        line[2 * size] = x
        line[2 * size + 1] = y
        size++
    }

    /** Marks the points that the line needs, and returns their number (Douglas and Peucker 1973). */
    private fun simplify(): Int {
        if (isKept.size < size) isKept = BooleanArray(maxOf(size, isKept.size * 2))
        isKept.fill(false, 0, size)
        isKept[0] = true
        isKept[size - 1] = true
        var kept = 2
        var waiting = 0
        fun push(from: Int, to: Int) {
            if (waiting + 2 > stack.size) stack = stack.copyOf(stack.size * 2)
            stack[waiting++] = from
            stack[waiting++] = to
        }
        push(0, size - 1)
        while (waiting > 0) {
            val to = stack[--waiting]
            val from = stack[--waiting]
            val x = line[2 * from]
            val y = line[2 * from + 1]
            val alongX = line[2 * to] - x
            val alongY = line[2 * to + 1] - y
            val square = alongX * alongX + alongY * alongY
            var farthest = -1
            var most = TOLERANCE * TOLERANCE
            for (i in from + 1 until to) {
                val offsetX = line[2 * i] - x
                val offsetY = line[2 * i + 1] - y
                // A ring starts and ends at the same point.
                val part = if (square == 0.0) 0.0 else ((offsetX * alongX + offsetY * alongY) / square).coerceIn(0.0, 1.0)
                val awayX = offsetX - part * alongX
                val awayY = offsetY - part * alongY
                val distance = awayX * awayX + awayY * awayY
                if (distance > most) {
                    most = distance
                    farthest = i
                }
            }
            if (farthest < 0) continue
            isKept[farthest] = true
            kept++
            push(from, farthest)
            push(farthest, to)
        }
        return kept
    }

    private companion object {
        /** Points closer to the line than this part of a step are left out. */
        const val TOLERANCE = 0.08
        const val ROWS_AT_ONCE = 16
    }
}
