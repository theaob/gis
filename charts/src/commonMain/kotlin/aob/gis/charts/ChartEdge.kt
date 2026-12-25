package aob.gis.charts

/**
 * A part of a line or an outline.
 *
 * @param number of the edge in the list of all edges.
 * @param isHidden true if it is not drawn, such as where a cell ends.
 * @param isHole true if it is a part of a hole in an area.
 */
internal class ChartEdge(val number: Int, val isReversed: Boolean, val isHidden: Boolean, val isHole: Boolean = false) {
    /** The points in the direction of the feature. */
    private fun points(edges: List<DoubleArray>): DoubleArray {
        val points = edges[number]
        return if (isReversed) DoubleArray(points.size) { points[points.size - 2 - (it and 1.inv()) + (it and 1)] } else points
    }

    companion object {
        /** The longest lines that can be drawn in one go. */
        fun join(parts: List<ChartEdge>, edges: List<DoubleArray>): List<DoubleArray> {
            val lines = ArrayList<DoubleArray>()
            val current = Points()
            for (part in parts) {
                if (part.isHidden) continue
                val points = part.points(edges)
                if (!current.endsAt(points)) {
                    if (current.size >= 4) lines += current.take()
                    current.clear()
                }
                current.add(points)
            }
            if (current.size >= 4) lines += current.take()
            return lines
        }

        /** Rings from edges that should be in order. If one doesn't follow, another one that fits is taken. */
        fun rings(parts: List<ChartEdge>, edges: List<DoubleArray>): List<DoubleArray> {
            val rings = ArrayList<DoubleArray>()
            val left = parts.mapTo(ArrayList()) { it.points(edges) }
            val current = Points()
            while (left.isNotEmpty()) {
                var next = left.removeAt(0)
                if (current.size > 0 && !current.endsAt(next)) {
                    val fitting = left.indexOfFirst(current::endsAt)
                    if (fitting >= 0) {
                        left.add(0, next)
                        next = left.removeAt(fitting + 1)
                    }
                }
                current.add(next)
                if (current.isClosed || left.isEmpty()) {
                    val ring = current.take()
                    if (ring.size >= 8) rings += ring
                    current.clear()
                }
            }
            return rings
        }
    }

    /** A line that grows. */
    private class Points {
        private var values = DoubleArray(64)
        var size = 0
            private set

        val isClosed: Boolean get() = size >= 8 && values[0] == values[size - 2] && values[1] == values[size - 1]

        fun endsAt(points: DoubleArray) = size > 0 && points[0] == values[size - 2] && points[1] == values[size - 1]

        /** Leaves out points that repeat the one before. */
        fun add(points: DoubleArray) {
            if (size + points.size > values.size) values = values.copyOf(maxOf(values.size * 2, size + points.size))
            for (i in points.indices step 2) {
                if (size > 0 && points[i] == values[size - 2] && points[i + 1] == values[size - 1]) continue
                values[size++] = points[i]
                values[size++] = points[i + 1]
            }
        }

        fun take(): DoubleArray = values.copyOf(size)
        fun clear() {
            size = 0
        }
    }
}
