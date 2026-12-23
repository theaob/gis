package aob.gis.geometry

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * Cuts polygons into triangles by clipping ears, sped up by sorting the points along a Z-order
 * curve. An object can be used again and again, which saves memory, but not from two threads.
 *
 * It follows the method of the JavaScript library Earcut:
 *
 * ISC License. Copyright (c) 2024, Mapbox. Permission to use, copy, modify, and/or distribute this
 * software for any purpose with or without fee is hereby granted, provided that the above copyright
 * notice and this permission notice appear in all copies. THE SOFTWARE IS PROVIDED "AS IS" AND THE
 * AUTHOR DISCLAIMS ALL WARRANTIES WITH REGARD TO THIS SOFTWARE INCLUDING ALL IMPLIED WARRANTIES OF
 * MERCHANTABILITY AND FITNESS. IN NO EVENT SHALL THE AUTHOR BE LIABLE FOR ANY SPECIAL, DIRECT,
 * INDIRECT, OR CONSEQUENTIAL DAMAGES OR ANY DAMAGES WHATSOEVER RESULTING FROM LOSS OF USE, DATA OR
 * PROFITS, WHETHER IN AN ACTION OF CONTRACT, NEGLIGENCE OR OTHER TORTIOUS ACTION, ARISING OUT OF OR
 * IN CONNECTION WITH THE USE OR PERFORMANCE OF THIS SOFTWARE.
 */
public class Triangulator {
    // One node for each corner of what is left of the polygon, linked in a ring. Bridges to holes
    // add nodes, so a point can have more than one.
    private var point = IntArray(64)
    private var x = DoubleArray(64)
    private var y = DoubleArray(64)
    private var previous = IntArray(64)
    private var next = IntArray(64)
    private var z = IntArray(64)
    private var previousZ = IntArray(64)
    private var nextZ = IntArray(64)
    private var isSteiner = BooleanArray(64)
    private var nodes = 0

    /** Corners of the triangles, three point numbers each, after [triangulate]. */
    public var triangles: IntArray = IntArray(0)
        private set

    // Lowest corner and scale of the Z-order curve. A scale of 0 means that it is not used.
    private var minX = 0.0
    private var minY = 0.0
    private var scale = 0.0

    /**
     * Fills [triangles] and returns how many there are.
     *
     * Rings may run in either direction. A last point that repeats the first is allowed. Rings that
     * cross themselves give a result that covers about the right area, but not exactly.
     *
     * @param coordinates `x, y` of each point.
     * @param ringEnds end of each ring, counted in points. The first ring is the outline, and the
     * others are holes.
     */
    public fun triangulate(coordinates: DoubleArray, ringEnds: IntArray, rings: Int = ringEnds.size): Int {
        nodes = 0
        triangleInts = 0
        if (rings == 0) return 0
        var outer = link(coordinates, 0, ringEnds[0], true)
        if (outer < 0 || next[outer] == previous[outer]) return 0
        if (rings > 1) outer = joinHoles(coordinates, ringEnds, rings, outer)

        scale = 0.0
        if (ringEnds[rings - 1] > SORT_FROM_POINTS) {
            minX = Double.POSITIVE_INFINITY
            minY = Double.POSITIVE_INFINITY
            var maxX = Double.NEGATIVE_INFINITY
            var maxY = Double.NEGATIVE_INFINITY
            for (i in 0 until ringEnds[0]) {
                minX = min(minX, coordinates[2 * i])
                minY = min(minY, coordinates[2 * i + 1])
                maxX = max(maxX, coordinates[2 * i])
                maxY = max(maxY, coordinates[2 * i + 1])
            }
            val size = max(maxX - minX, maxY - minY)
            scale = if (size > 0.0) 32767.0 / size else 0.0
        }
        clipEars(outer, 0)
        return triangleInts / 3
    }

    private var triangleInts = 0

    private fun addTriangle(a: Int, b: Int, c: Int) {
        if (triangleInts + 3 > triangles.size) triangles = triangles.copyOf(max(triangles.size * 2, 192))
        triangles[triangleInts++] = point[a]
        triangles[triangleInts++] = point[b]
        triangles[triangleInts++] = point[c]
    }

    /** Links the points of a ring in the wanted direction, and returns the last node. */
    private fun link(coordinates: DoubleArray, from: Int, to: Int, clockwise: Boolean): Int {
        var sum = 0.0
        var j = to - 1
        for (i in from until to) {
            sum += (coordinates[2 * j] - coordinates[2 * i]) * (coordinates[2 * i + 1] + coordinates[2 * j + 1])
            j = i
        }
        var last = -1
        if (clockwise == (sum > 0)) {
            for (i in from until to) last = insert(i, coordinates[2 * i], coordinates[2 * i + 1], last)
        } else {
            for (i in to - 1 downTo from) last = insert(i, coordinates[2 * i], coordinates[2 * i + 1], last)
        }
        if (last >= 0 && isSame(last, next[last])) {
            val following = next[last]
            remove(last)
            last = following
        }
        return last
    }

    /** Leaves out points that repeat the one before or lie on a straight line. */
    private fun clean(start: Int, end: Int = start): Int {
        if (start < 0) return start
        var stop = end
        var p = start
        do {
            var again = false
            if (!isSteiner[p] && (isSame(p, next[p]) || area(previous[p], p, next[p]) == 0.0)) {
                remove(p)
                stop = previous[p]
                p = stop
                if (p == next[p]) break
                again = true
            } else {
                p = next[p]
            }
        } while (again || p != stop)
        return stop
    }

    private fun clipEars(start: Int, pass: Int) {
        if (start < 0) return
        var ear = start
        if (pass == 0 && scale != 0.0) sortByZ(ear)
        var stop = ear
        while (previous[ear] != next[ear]) {
            val before = previous[ear]
            val after = next[ear]
            if (if (scale != 0.0) isEarByZ(ear) else isEar(ear)) {
                addTriangle(before, ear, after)
                remove(ear)
                // Leaving out the next corner gives fewer thin triangles.
                ear = next[after]
                stop = next[after]
                continue
            }
            ear = after
            if (ear == stop) {
                // No ear is left, so the ring needs repair.
                when (pass) {
                    0 -> clipEars(clean(ear), 1)
                    1 -> clipEars(cutCrossings(clean(ear)), 2)
                    2 -> splitInTwo(ear)
                }
                return
            }
        }
    }

    private fun isEar(b: Int): Boolean {
        val a = previous[b]
        val c = next[b]
        if (area(a, b, c) >= 0) return false
        val left = min(x[a], min(x[b], x[c]))
        val bottom = min(y[a], min(y[b], y[c]))
        val right = max(x[a], max(x[b], x[c]))
        val top = max(y[a], max(y[b], y[c]))
        var p = next[c]
        while (p != a) {
            if (blocks(p, a, b, c, left, bottom, right, top)) return false
            p = next[p]
        }
        return true
    }

    private fun isEarByZ(b: Int): Boolean {
        val a = previous[b]
        val c = next[b]
        if (area(a, b, c) >= 0) return false
        val left = min(x[a], min(x[b], x[c]))
        val bottom = min(y[a], min(y[b], y[c]))
        val right = max(x[a], max(x[b], x[c]))
        val top = max(y[a], max(y[b], y[c]))
        val minZ = zOrder(left, bottom)
        val maxZ = zOrder(right, top)
        // Looks in both directions at once, as a blocking point is usually near.
        var p = previousZ[b]
        var n = nextZ[b]
        while (p >= 0 && z[p] >= minZ && n >= 0 && z[n] <= maxZ) {
            if (p != a && p != c && blocks(p, a, b, c, left, bottom, right, top)) return false
            p = previousZ[p]
            if (n != a && n != c && blocks(n, a, b, c, left, bottom, right, top)) return false
            n = nextZ[n]
        }
        while (p >= 0 && z[p] >= minZ) {
            if (p != a && p != c && blocks(p, a, b, c, left, bottom, right, top)) return false
            p = previousZ[p]
        }
        while (n >= 0 && z[n] <= maxZ) {
            if (n != a && n != c && blocks(n, a, b, c, left, bottom, right, top)) return false
            n = nextZ[n]
        }
        return true
    }

    private fun blocks(
        p: Int, a: Int, b: Int, c: Int, left: Double, bottom: Double, right: Double, top: Double,
    ): Boolean = x[p] >= left && x[p] <= right && y[p] >= bottom && y[p] <= top &&
        !(x[a] == x[p] && y[a] == y[p]) &&
        isInside(x[a], y[a], x[b], y[b], x[c], y[c], x[p], y[p]) && area(previous[p], p, next[p]) >= 0

    /** Cuts off small crossings, where two edges with one edge between them meet. */
    private fun cutCrossings(first: Int): Int {
        var start = first
        var p = start
        do {
            val a = previous[p]
            val b = next[next[p]]
            if (!isSame(a, b) && crosses(a, p, next[p], b) && isLocallyInside(a, b) && isLocallyInside(b, a)) {
                addTriangle(a, p, b)
                remove(p)
                remove(next[p])
                p = b
                start = b
            }
            p = next[p]
        } while (p != start)
        return clean(p)
    }

    /** Cuts the ring along a diagonal, and goes on with both halves. */
    private fun splitInTwo(start: Int) {
        var a = start
        do {
            var b = next[next[a]]
            while (b != previous[a]) {
                if (point[a] != point[b] && isDiagonal(a, b)) {
                    val other = split(a, b)
                    clipEars(clean(a, next[a]), 0)
                    clipEars(clean(other, next[other]), 0)
                    return
                }
                b = next[b]
            }
            a = next[a]
        } while (a != start)
    }

    /** Joins every hole to the outline by a bridge, from left to right. */
    private fun joinHoles(coordinates: DoubleArray, ringEnds: IntArray, rings: Int, first: Int): Int {
        val holes = ArrayList<Int>(rings - 1)
        for (ring in 1 until rings) {
            val hole = link(coordinates, ringEnds[ring - 1], ringEnds[ring], false)
            if (hole < 0) continue
            if (hole == next[hole]) isSteiner[hole] = true
            holes += leftmost(hole)
        }
        holes.sortWith { a, b ->
            when {
                x[a] != x[b] -> x[a].compareTo(x[b])
                y[a] != y[b] -> y[a].compareTo(y[b])
                else -> slope(a).compareTo(slope(b))
            }
        }
        var outer = first
        for (hole in holes) {
            val bridge = findBridge(hole, outer)
            if (bridge < 0) continue
            val back = split(bridge, hole)
            clean(back, next[back])
            outer = clean(bridge, next[bridge])
        }
        return outer
    }

    private fun slope(node: Int): Double = (y[next[node]] - y[node]) / (x[next[node]] - x[node])

    /** Finds a point of the outline that a hole can be joined to (Eberly's method). */
    private fun findBridge(hole: Int, outer: Int): Int {
        val hx = x[hole]
        val hy = y[hole]
        var best = -1
        var bestX = Double.NEGATIVE_INFINITY
        if (isSame(hole, outer)) return outer
        // The nearest edge to the left of the hole. The end of it with the smaller x comes first.
        var p = outer
        do {
            val n = next[p]
            if (isSame(hole, n)) return n
            if (hy <= y[p] && hy >= y[n] && y[n] != y[p]) {
                val crossing = x[p] + (hy - y[p]) * (x[n] - x[p]) / (y[n] - y[p])
                if (crossing <= hx && crossing > bestX) {
                    bestX = crossing
                    best = if (x[p] < x[n]) p else n
                    if (crossing == hx) return best
                }
            }
            p = n
        } while (p != outer)
        if (best < 0) return -1

        // Points in the triangle between the hole, the crossing and that end are in the way. Of
        // them, the one with the smallest angle can be reached.
        val stop = best
        val mx = x[best]
        val my = y[best]
        var smallest = Double.POSITIVE_INFINITY
        p = best
        do {
            if (hx >= x[p] && x[p] >= mx && hx != x[p] &&
                isInside(if (hy < my) hx else bestX, hy, mx, my, if (hy < my) bestX else hx, hy, x[p], y[p])
            ) {
                val angle = abs(hy - y[p]) / (hx - x[p])
                if (isLocallyInside(p, hole) && (
                        angle < smallest || (
                            angle == smallest &&
                                (x[p] > x[best] || (x[p] == x[best] && sectorContains(best, p)))
                            )
                        )
                ) {
                    best = p
                    smallest = angle
                }
            }
            p = next[p]
        } while (p != stop)
        return best
    }

    private fun sectorContains(m: Int, p: Int): Boolean =
        area(previous[m], m, previous[p]) < 0 && area(next[p], m, next[m]) < 0

    private fun sortByZ(start: Int) {
        var count = 0
        var p = start
        do {
            z[p] = zOrder(x[p], y[p])
            count++
            p = next[p]
        } while (p != start)
        // Sorted as one number each: the place on the curve, then the node.
        val order = LongArray(count)
        for (i in 0 until count) {
            order[i] = (z[p].toLong() shl 32) or p.toLong()
            p = next[p]
        }
        order.sort()
        var last = -1
        for (entry in order) {
            val node = entry.toInt()
            previousZ[node] = last
            nextZ[node] = -1
            if (last >= 0) nextZ[last] = node
            last = node
        }
    }

    private fun zOrder(x: Double, y: Double): Int =
        spread(((x - minX) * scale).toInt()) or (spread(((y - minY) * scale).toInt()) shl 1)

    private fun spread(value: Int): Int {
        var v = value and 0x7FFF
        v = (v or (v shl 8)) and 0x00FF00FF
        v = (v or (v shl 4)) and 0x0F0F0F0F
        v = (v or (v shl 2)) and 0x33333333
        return (v or (v shl 1)) and 0x55555555
    }

    private fun leftmost(start: Int): Int {
        var p = start
        var left = start
        do {
            if (x[p] < x[left] || (x[p] == x[left] && y[p] < y[left])) left = p
            p = next[p]
        } while (p != start)
        return left
    }

    private fun isInside(
        ax: Double, ay: Double, bx: Double, by: Double, cx: Double, cy: Double, px: Double, py: Double,
    ): Boolean = (cx - px) * (ay - py) >= (ax - px) * (cy - py) &&
        (ax - px) * (by - py) >= (bx - px) * (ay - py) &&
        (bx - px) * (cy - py) >= (cx - px) * (by - py)

    private fun isDiagonal(a: Int, b: Int): Boolean =
        point[next[a]] != point[b] && point[previous[a]] != point[b] && !crossesRing(a, b) && (
            isLocallyInside(a, b) && isLocallyInside(b, a) && hasMiddleInside(a, b) &&
                (area(previous[a], a, previous[b]) != 0.0 || area(a, previous[b], b) != 0.0) ||
                isSame(a, b) && area(previous[a], a, next[a]) > 0 && area(previous[b], b, next[b]) > 0
            )

    private fun area(p: Int, q: Int, r: Int): Double = (y[q] - y[p]) * (x[r] - x[q]) - (x[q] - x[p]) * (y[r] - y[q])

    private fun isSame(a: Int, b: Int): Boolean = x[a] == x[b] && y[a] == y[b]

    private fun crosses(p1: Int, q1: Int, p2: Int, q2: Int): Boolean {
        val o1 = sign(area(p1, q1, p2))
        val o2 = sign(area(p1, q1, q2))
        val o3 = sign(area(p2, q2, p1))
        val o4 = sign(area(p2, q2, q1))
        return (o1 != o2 && o3 != o4) || (o1 == 0 && isOnEdge(p1, p2, q1)) || (o2 == 0 && isOnEdge(p1, q2, q1)) ||
            (o3 == 0 && isOnEdge(p2, p1, q2)) || (o4 == 0 && isOnEdge(p2, q1, q2))
    }

    private fun isOnEdge(p: Int, q: Int, r: Int): Boolean =
        x[q] <= max(x[p], x[r]) && x[q] >= min(x[p], x[r]) && y[q] <= max(y[p], y[r]) && y[q] >= min(y[p], y[r])

    private fun sign(value: Double): Int = if (value > 0) 1 else if (value < 0) -1 else 0

    private fun crossesRing(a: Int, b: Int): Boolean {
        var p = a
        do {
            val n = next[p]
            if (point[p] != point[a] && point[n] != point[a] && point[p] != point[b] && point[n] != point[b] &&
                crosses(p, n, a, b)
            ) return true
            p = n
        } while (p != a)
        return false
    }

    private fun isLocallyInside(a: Int, b: Int): Boolean = if (area(previous[a], a, next[a]) < 0) {
        area(a, b, next[a]) >= 0 && area(a, previous[a], b) >= 0
    } else {
        area(a, b, previous[a]) < 0 || area(a, next[a], b) < 0
    }

    private fun hasMiddleInside(a: Int, b: Int): Boolean {
        val px = (x[a] + x[b]) / 2
        val py = (y[a] + y[b]) / 2
        var inside = false
        var p = a
        do {
            val n = next[p]
            if ((y[p] > py) != (y[n] > py) && y[n] != y[p] &&
                px < (x[n] - x[p]) * (py - y[p]) / (y[n] - y[p]) + x[p]
            ) inside = !inside
            p = n
        } while (p != a)
        return inside
    }

    /** Links two points by a bridge. One ring becomes two, or a ring and its hole become one. */
    private fun split(a: Int, b: Int): Int {
        val a2 = newNode(point[a], x[a], y[a])
        val b2 = newNode(point[b], x[b], y[b])
        val afterA = next[a]
        val beforeB = previous[b]
        next[a] = b
        previous[b] = a
        next[a2] = afterA
        previous[afterA] = a2
        next[b2] = a2
        previous[a2] = b2
        next[beforeB] = b2
        previous[b2] = beforeB
        return b2
    }

    private fun insert(point: Int, x: Double, y: Double, last: Int): Int {
        val node = newNode(point, x, y)
        if (last < 0) {
            previous[node] = node
            next[node] = node
        } else {
            next[node] = next[last]
            previous[node] = last
            previous[next[last]] = node
            next[last] = node
        }
        return node
    }

    private fun remove(node: Int) {
        next[previous[node]] = next[node]
        previous[next[node]] = previous[node]
        if (previousZ[node] >= 0) nextZ[previousZ[node]] = nextZ[node]
        if (nextZ[node] >= 0) previousZ[nextZ[node]] = previousZ[node]
    }

    private fun newNode(number: Int, nodeX: Double, nodeY: Double): Int {
        if (nodes == point.size) {
            val size = nodes * 2
            point = point.copyOf(size)
            x = x.copyOf(size)
            y = y.copyOf(size)
            previous = previous.copyOf(size)
            next = next.copyOf(size)
            z = z.copyOf(size)
            previousZ = previousZ.copyOf(size)
            nextZ = nextZ.copyOf(size)
            isSteiner = isSteiner.copyOf(size)
        }
        point[nodes] = number
        x[nodes] = nodeX
        y[nodes] = nodeY
        previousZ[nodes] = -1
        nextZ[nodes] = -1
        isSteiner[nodes] = false
        return nodes++
    }

    private companion object {
        /** Sorting pays off only for larger polygons. */
        const val SORT_FROM_POINTS = 80
    }
}
