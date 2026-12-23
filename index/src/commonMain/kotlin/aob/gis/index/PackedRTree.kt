package aob.gis.index

import aob.gis.geometry.Bounds
import aob.gis.geometry.GeometryBatch
import kotlin.math.floor

/** Receives the ids found by a search. Return false to stop. */
public fun interface IdVisitor {
    public fun visit(id: Int): Boolean
}

/**
 * A read-only spatial index over boxes, packed into two flat arrays.
 *
 * Boxes are sorted along a Hilbert curve and grouped 16 at a time. Building is much faster than
 * inserting one box at a time, and no node objects are created. To change the data, build again.
 */
public class PackedRTree private constructor(
    /** Number of boxes in the index, including empty ones. */
    public val size: Int,
    /** `minX, minY, maxX, maxY` of every node: the items first, then each level up to the root. */
    private val boxes: DoubleArray,
    /** Item id for the bottom level, or the first child node for the levels above. */
    private val links: IntArray,
    /** End of each level, counted in nodes. */
    private val levelEnds: IntArray,
) {
    /** Visits every item whose box touches the given box, edges included, in no fixed order. */
    public fun search(minX: Double, minY: Double, maxX: Double, maxY: Double, visitor: IdVisitor) {
        if (links.isEmpty()) return
        val itemsEnd = levelEnds[0]
        // Each level adds at most one group of children to the pending nodes.
        val pending = IntArray(levelEnds.size * NODE_SIZE + 1)
        var pendingSize = 0
        var node = links.size - 1
        if (!touches(node, minX, minY, maxX, maxY)) return
        while (true) {
            if (node < itemsEnd) {
                if (!visitor.visit(links[node])) return
            } else {
                val first = links[node]
                val end = minOf(first + NODE_SIZE, levelEndOf(first))
                for (child in first until end) {
                    if (touches(child, minX, minY, maxX, maxY)) pending[pendingSize++] = child
                }
            }
            if (pendingSize == 0) return
            node = pending[--pendingSize]
        }
    }

    public fun search(bounds: Bounds, visitor: IdVisitor): Unit =
        search(bounds.minX, bounds.minY, bounds.maxX, bounds.maxY, visitor)

    private fun touches(node: Int, minX: Double, minY: Double, maxX: Double, maxY: Double): Boolean {
        val at = node * 4
        return boxes[at] <= maxX && boxes[at + 1] <= maxY && boxes[at + 2] >= minX && boxes[at + 3] >= minY
    }

    private fun levelEndOf(node: Int): Int {
        for (end in levelEnds) if (node < end) return end
        return links.size
    }

    public companion object {
        private const val NODE_SIZE = 16
        private const val HILBERT_MAX = 0xFFFF

        /**
         * Indexes [boxes], which holds `minX, minY, maxX, maxY` for each item. The id of an item
         * is its position. Empty boxes (`minX > maxX` or `NaN`) are never found.
         */
        public fun build(boxes: DoubleArray): PackedRTree {
            require(boxes.size % 4 == 0) { "Each box needs 4 numbers, but the array holds ${boxes.size}" }
            val count = boxes.size / 4
            val usable = IntArray(count)
            var items = 0
            var minX = Double.POSITIVE_INFINITY
            var minY = Double.POSITIVE_INFINITY
            var maxX = Double.NEGATIVE_INFINITY
            var maxY = Double.NEGATIVE_INFINITY
            for (id in 0 until count) {
                val at = id * 4
                if (!(boxes[at] <= boxes[at + 2] && boxes[at + 1] <= boxes[at + 3])) continue
                usable[items++] = id
                minX = minOf(minX, boxes[at])
                minY = minOf(minY, boxes[at + 1])
                maxX = maxOf(maxX, boxes[at + 2])
                maxY = maxOf(maxY, boxes[at + 3])
            }
            if (items == 0) return PackedRTree(count, DoubleArray(0), IntArray(0), IntArray(0))

            // The curve position goes in the high half and the id in the low half, so that sorting
            // plain longs also sorts the ids.
            val scaleX = if (maxX > minX) HILBERT_MAX / (maxX - minX) else 0.0
            val scaleY = if (maxY > minY) HILBERT_MAX / (maxY - minY) else 0.0
            val keys = LongArray(items) {
                val at = usable[it] * 4
                val x = floor(((boxes[at] + boxes[at + 2]) / 2 - minX) * scaleX).toInt()
                val y = floor(((boxes[at + 1] + boxes[at + 3]) / 2 - minY) * scaleY).toInt()
                (hilbert(x, y).toLong() shl 32) or usable[it].toLong()
            }
            keys.sort()

            val levels = ArrayList<Int>()
            var width = items
            var nodes = items
            levels.add(nodes)
            do {
                width = (width + NODE_SIZE - 1) / NODE_SIZE
                nodes += width
                levels.add(nodes)
            } while (width > 1)

            val nodeBoxes = DoubleArray(nodes * 4)
            val links = IntArray(nodes)
            for (i in 0 until items) {
                val id = keys[i].toInt()
                links[i] = id
                boxes.copyInto(nodeBoxes, i * 4, id * 4, id * 4 + 4)
            }
            var levelStart = 0
            var node = items
            for (level in 0 until levels.size - 1) {
                val levelEnd = levels[level]
                for (first in levelStart until levelEnd step NODE_SIZE) {
                    links[node] = first
                    writeUnion(nodeBoxes, first, minOf(first + NODE_SIZE, levelEnd), node++)
                }
                levelStart = levelEnd
            }
            return PackedRTree(count, nodeBoxes, links, levels.toIntArray())
        }

        /** Indexes the bounds of every geometry. The id of an item is its position in [batch]. */
        public fun build(batch: GeometryBatch): PackedRTree {
            val boxes = DoubleArray(batch.size * 4)
            for (i in 0 until batch.size) {
                val bounds = batch.bounds(i)
                boxes[i * 4] = bounds.minX
                boxes[i * 4 + 1] = bounds.minY
                boxes[i * 4 + 2] = bounds.maxX
                boxes[i * 4 + 3] = bounds.maxY
            }
            return build(boxes)
        }

        private fun writeUnion(boxes: DoubleArray, from: Int, to: Int, target: Int) {
            var minX = Double.POSITIVE_INFINITY
            var minY = Double.POSITIVE_INFINITY
            var maxX = Double.NEGATIVE_INFINITY
            var maxY = Double.NEGATIVE_INFINITY
            for (i in from until to) {
                minX = minOf(minX, boxes[i * 4])
                minY = minOf(minY, boxes[i * 4 + 1])
                maxX = maxOf(maxX, boxes[i * 4 + 2])
                maxY = maxOf(maxY, boxes[i * 4 + 3])
            }
            boxes[target * 4] = minX
            boxes[target * 4 + 1] = minY
            boxes[target * 4 + 2] = maxX
            boxes[target * 4 + 3] = maxY
        }

        /** Distance along a 16-bit Hilbert curve, as an unsigned 32-bit number. */
        internal fun hilbert(x: Int, y: Int): UInt {
            var px = x
            var py = y
            var distance = 0u
            var side = 1 shl 15
            while (side > 0) {
                val right = if (px and side != 0) 1 else 0
                val up = if (py and side != 0) 1 else 0
                distance += side.toUInt() * side.toUInt() * ((3 * right) xor up).toUInt()
                if (up == 0) {
                    if (right == 1) {
                        px = HILBERT_MAX - px
                        py = HILBERT_MAX - py
                    }
                    val swap = px
                    px = py
                    py = swap
                }
                side = side shr 1
            }
            return distance
        }
    }
}
