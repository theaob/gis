package aob.gis.map

import aob.gis.geometry.Triangulator
import aob.gis.projection.AzimuthalEquidistant
import aob.gis.projection.Gnomonic
import aob.gis.projection.Geodesic
import aob.gis.projection.LambertConformalConic
import aob.gis.projection.PolarStereographic
import aob.gis.projection.Projection
import aob.gis.projection.forward
import aob.gis.projection.inverse
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.round
import kotlin.math.sign
import kotlin.math.sin

/**
 * Turns shapes into the triangles, line pieces and arrowheads that the shape shader draws. All of
 * them have the same kind of record, so a layer needs one drawing command, and shapes cover each
 * other in the right order.
 */
internal class ShapeTessellator(private val projection: Projection, private val grid: WorldGrid) {
    var records = IntArray(64 * RECORD_SIZE)
        private set
    var count = 0
        private set

    /** Longest way from left to right in one record since [start], in grid units. */
    var widest = 0.0
        private set

    /** On the globe, a longer line would leave the ground by too much. */
    private val longEdge = if (grid.isGlobe) GLOBE_EDGE_DEGREES else EdgeSplitter.LONG_EDGE_DEGREES
    private val triangulator = Triangulator()
    private val inner = InnerPoints()
    private val outline = OutlinePoints()

    /** End of each ring in [inner], if it has the whole outline of the current shape. */
    private var wholeRings: IntArray? = null

    fun start() {
        count = 0
        widest = 0.0
    }

    /** Appends the records of a shape. */
    fun add(shape: Shape) {
        val style = shape.style
        val form = shape.form
        var rings = form.rings()
        if (form is PointForm) {
            addPoint(form, style)
            return
        }
        if (shape.greatCircle || form is CorridorForm) rings = rings.map { followGreatCircles(it, form.isArea) }
        wholeRings = null
        if (form.isArea && style.fillOpacity > 0f) fill(rings, insideLatitude(form, rings[0]), style)
        if (style.lineWidth <= 0f || style.lineOpacity <= 0f) return
        val whole = wholeRings
        if (whole != null) {
            // The points of the filled inside are the same, and finding them is most of the work.
            for (ring in whole.indices) {
                outline.clear()
                outline.addRing(inner.points, if (ring == 0) 0 else whole[ring - 1], whole[ring])
                outline.addPieces(style, closed = true, startSeen = true, endSeen = true)
            }
            return
        }
        for (ring in rings) stroke(ring, form.isArea, style)
    }

    /** A place on the pole's side of an outline that runs around a pole. */
    private fun insideLatitude(form: ShapeForm, ring: DoubleArray): Double = when (form) {
        is EllipseForm -> form.latitude
        is SectorForm -> form.latitude
        is RectangleForm -> form.latitude
        else -> (1 until ring.size step 2).sumOf { ring[it] }
    }

    // ---- Lines

    private fun addPoint(form: PointForm, style: ShapeStyle) {
        val place = form.center
        projection.forward(place, 0, place, 0, 1)
        if (place[0].isNaN()) return
        outline.clear()
        outline.points.add(place[0], place[1])
        outline.addPieces(style, closed = false, startSeen = false, endSeen = false)
    }

    private fun stroke(ring: DoubleArray, closed: Boolean, style: ShapeStyle) {
        val points = ring.size / 2
        val edges = if (closed) points else points - 1
        val unwrapped = DoubleArray((edges + 1) * 2)
        unwrapped[0] = ring[0]
        unwrapped[1] = ring[1]
        for (i in 1..edges) {
            val from = 2 * ((i - 1) % points)
            val to = 2 * (i % points)
            unwrapped[2 * i] = unwrapped[2 * i - 2] + degreesBetween(ring[from], ring[to])
            unwrapped[2 * i + 1] = ring[to + 1]
        }
        // A ring that comes back to its start must do so exactly, or its ends would not join.
        val turns = round((unwrapped[2 * edges] - ring[0]) / 360.0)
        if (closed) unwrapped[2 * edges] = ring[0] + turns * 360.0
        // Only a projection with a gap between its sides cares about whole turns.
        if (projection.area.width < 360.0) {
            for (i in 0..edges) unwrapped[2 * i] -= 360.0 * round((unwrapped[2 * i] - middleLongitude) / 360.0)
        }
        val projected = DoubleArray(unwrapped.size)
        projection.forward(unwrapped, 0, projected, 0, edges + 1)
        outline.clear()
        for (i in 0 until edges) {
            outline.addEdge(
                unwrapped[2 * i], unwrapped[2 * i + 1], projected[2 * i], projected[2 * i + 1],
                unwrapped[2 * i + 2], unwrapped[2 * i + 3], projected[2 * i + 2], projected[2 * i + 3],
            )
        }
        outline.addPieces(style, closed, !projected[0].isNaN(), !projected[2 * edges].isNaN())
    }

    private val middleLongitude = (projection.area.minX + projection.area.maxX) / 2

    /** The visible pieces of an outline. */
    private inner class OutlinePoints : EdgeSplitter(projection, SHORT_EDGE_DEGREES, MAX_ERROR_METRES, longEdge) {
        val points = PointList()

        /** First point of each piece after the first. */
        private val breaks = ArrayList<Int>()

        fun clear() {
            points.clear()
            breaks.clear()
        }

        /** Points of [InnerPoints], where the first point of a ring is stored last. */
        fun addRing(ring: PointList, from: Int, to: Int) {
            points.add(ring.x(to - 1), ring.y(to - 1))
            for (i in from until to) points.add(ring.x(i), ring.y(i))
        }

        override fun add(x0: Double, y0: Double, x1: Double, y1: Double) {
            val last = points.size - 1
            if (last < 0 || points.x(last) != x0 || points.y(last) != y0) {
                if (last >= 0) breaks += points.size
                points.add(x0, y0)
            }
            points.add(x1, y1)
        }

        fun addPieces(style: ShapeStyle, closed: Boolean, startSeen: Boolean, endSeen: Boolean) {
            if (points.size == 0) return
            val isWhole = breaks.isEmpty() && startSeen && endSeen
            val color = toColor(style.lineRgb, style.lineOpacity)
            var from = 0
            for (piece in 0..breaks.size) {
                val to = if (piece < breaks.size) breaks[piece] else points.size
                addPiece(
                    from, to, closed && isWhole, style, color,
                    startArrow = style.startArrow && !closed && startSeen && piece == 0,
                    endArrow = style.endArrow && !closed && endSeen && piece == breaks.size,
                )
                from = to
            }
        }

        private fun addPiece(
            from: Int, to: Int, closed: Boolean, style: ShapeStyle, color: Int, startArrow: Boolean, endArrow: Boolean,
        ) {
            // Points closer than one grid unit fall together.
            val xs = IntArray(to - from)
            val ys = IntArray(to - from)
            val distances = DoubleArray(to - from)
            var size = 0
            var distance = 0.0
            for (i in from until to) {
                val x = unitsX(points.x(i))
                val y = unitsY(points.y(i))
                if (size > 0 && x == xs[size - 1] && y == ys[size - 1]) continue
                if (size > 0) {
                    // On the globe, dashes keep their length away from the equator.
                    val share = if (grid.isGlobe) cos((y.toDouble() + ys[size - 1]) / 2 * GlobeCamera.RADIANS_PER_UNIT) else 1.0
                    distance += kotlin.math.hypot((x - xs[size - 1]) * share, y.toDouble() - ys[size - 1])
                }
                xs[size] = x
                ys[size] = y
                distances[size++] = distance
            }
            val width = style.lineWidth.toRawBits()
            if (size == 1) {
                addRecord(xs[0], ys[0], xs[0], ys[0], xs[0], ys[0], xs[0], ys[0], color, LINE, width, 0)
                return
            }
            val joins = closed && size > 2 && xs[0] == xs[size - 1] && ys[0] == ys[size - 1]
            for (i in 0 until size - 1) {
                var kind = LINE or (style.dash.ordinal shl STYLE_SHIFT)
                val before = if (i > 0) i - 1 else if (joins) size - 2 else -1
                val after = if (i + 2 < size) i + 2 else if (joins) 1 else -1
                if (before >= 0) kind = kind or HAS_PREVIOUS
                if (after >= 0) kind = kind or HAS_NEXT
                if (startArrow && i == 0) kind = kind or START_ARROW
                if (endArrow && i == size - 2) kind = kind or END_ARROW
                widest = maxOf(widest, abs((xs[i + 1] - xs[i]).toDouble()))
                addRecord(
                    xs[i], ys[i], xs[i + 1], ys[i + 1], xs[maxOf(before, 0)], ys[maxOf(before, 0)],
                    xs[maxOf(after, 0)], ys[maxOf(after, 0)], color, kind, width, WorldGrid.wrap(distances[i]),
                )
            }
            if (startArrow) {
                addRecord(xs[1], ys[1], xs[0], ys[0], xs[0], ys[0], xs[0], ys[0], color, ARROW, width, 0)
            }
            if (endArrow) {
                val tip = size - 1
                addRecord(xs[tip - 1], ys[tip - 1], xs[tip], ys[tip], xs[tip], ys[tip], xs[tip], ys[tip], color, ARROW, width, 0)
            }
        }
    }

    // ---- Areas

    private fun fill(rings: List<DoubleArray>, insideLatitude: Double, style: ShapeStyle) {
        val area = projection.area
        val outer = unwrap(rings[0])
        val outerTurns = turns(rings[0])
        val parts = ArrayList<PointList>(rings.size)
        parts += outer
        var bandHole = -1
        if (outerTurns != 0) {
            // The ring runs around a pole. On a map with a left and a right edge it is a line from
            // one to the other, and the inside reaches from there to the pole or to such a hole.
            bandHole = (1 until rings.size).firstOrNull { turns(rings[it]) != 0 } ?: -1
            val start = outer.x(0)
            outer.add(start + 360.0 * outerTurns, outer.y(0))
            if (bandHole >= 0) {
                val hole = unwrap(rings[bandHole])
                hole.add(hole.x(0) + 360.0 * turns(rings[bandHole]), hole.y(0))
                val sameWay = turns(rings[bandHole]) == outerTurns
                val first = if (sameWay) 0 else hole.size - 1
                val shift = 360.0 * round((start - hole.x(first)) / 360.0)
                for (i in 0 until hole.size) {
                    val at = if (sameWay) hole.size - 1 - i else i
                    outer.add(hole.x(at) + shift, hole.y(at))
                }
            } else {
                val pole = if (insideLatitude >= 0) 90.0 else -90.0
                outer.add(start + 360.0 * outerTurns, pole)
                outer.add(start, pole)
            }
        }
        val middle = (outer.minX() + outer.maxX()) / 2
        for (i in 1 until rings.size) {
            if (i == bandHole || turns(rings[i]) != 0) continue
            val hole = unwrap(rings[i])
            hole.shiftX(360.0 * round((middle - (hole.minX() + hole.maxX()) / 2) / 360.0))
            parts += hole
        }

        edgeOfMap?.let { return fillInside(it, rings, parts, bandHole, style) }

        val below = parts.map { it.clip(1, area.minY, true).clip(1, area.maxY, false) }
        if (below[0].size < 3) return
        // Clipping gives back the same list if there was nothing to cut.
        val isWhole = outerTurns == 0 && parts.size == rings.size && parts.indices.all { below[it] === parts[it] && parts[it].size >= 3 }
        val left = below[0].minX()
        val right = below[0].maxX()
        if (area.width < 360.0) {
            // A rounding error must not push the edge out of the area.
            val from = area.minX + 1e-9
            val to = area.maxX - 1e-9
            for (turn in ceil((from - right) / 360.0).toInt()..floor((to - left) / 360.0).toInt()) {
                val shift = 360.0 * turn
                val seen = below.map { it.clip(0, from - shift, true).clip(0, to - shift, false) }
                fillPart(seen, shift, style)
                if (isWhole && seen.indices.all { seen[it] === below[it] }) wholeRings = ringEnds
            }
        } else if (projection.wrapsAround && right - left > MAX_FILL_DEGREES) {
            // A triangle wider than half the world would be drawn the other way round.
            val strips = ceil((right - left) / MAX_FILL_DEGREES).toInt()
            for (strip in 0 until strips) {
                val from = left + strip * MAX_FILL_DEGREES
                fillPart(below.map { it.clip(0, from, true).clip(0, from + MAX_FILL_DEGREES, false) }, 0.0, style)
            }
        } else {
            fillPart(below, 0.0, style)
            if (isWhole) wholeRings = ringEnds
        }
    }

    /** Of the last [fillPart]. */
    private var ringEnds = IntArray(0)

    private fun fillPart(rings: List<PointList>, shift: Double, style: ShapeStyle) {
        if (rings[0].size < 3) return
        inner.points.clear()
        val ends = IntArray(rings.size)
        var used = 0
        for (ring in rings) {
            if (ring.size < 3) continue
            inner.addRing(ring, shift)
            ends[used++] = inner.points.size
        }
        ringEnds = ends
        fillPoints(ends, used, style)
    }

    /** Fills what is in [inner]. */
    private fun fillPoints(ends: IntArray, used: Int, style: ShapeStyle) {
        val points = inner.points
        // Working near 0 keeps the precision for small shapes.
        val baseX = if (points.size > 0) points.x(0) else return
        val baseY = points.y(0)
        val local = DoubleArray(points.size * 2) { points.values[it] - if (it % 2 == 0) baseX else baseY }
        val triangles = triangulator.triangulate(local, ends, used)
        val color = toColor(style.fillRgb, style.fillOpacity)
        val kind = TRIANGLE or (style.fillPattern.ordinal shl STYLE_SHIFT)
        val corners = triangulator.triangles
        for (i in 0 until triangles) {
            val a = corners[3 * i]
            val b = corners[3 * i + 1]
            val c = corners[3 * i + 2]
            addTriangle(
                points.x(a), points.y(a), points.x(b), points.y(b), points.x(c), points.y(c), color, kind,
                if (grid.isGlobe) MOST_SPLITS else 0,
            )
        }
    }

    /**
     * The edge of a map that is a disc or a fan, or null for other maps. It is a ring that runs to the left.
     *
     * Next to the edge, an area on such a map can lie on both sides of what is missing. Cutting it in
     * degrees would leave edges on top of each other, which are very slow to divide into triangles.
     */
    private val edgeOfMap: MapEdge? by lazy(LazyThreadSafetyMode.NONE) {
        val bounds = projection.bounds
        val area = projection.area
        when (projection) {
            is AzimuthalEquidistant, is Gnomonic, is PolarStereographic -> {
                val radius = bounds.width / 2
                val steps = 720
                val ring = DoubleArray(2 * steps) {
                    val angle = 2 * PI * (it / 2) / steps
                    if (it % 2 == 0) (bounds.minX + bounds.maxX) / 2 + radius * cos(angle) else (bounds.minY + bounds.maxY) / 2 + radius * sin(angle)
                }
                MapEdge(ring, projection.inverse(DoubleArray(10) { ring[2 * (it / 2 * steps / 5) + it % 2] }))
            }
            is LambertConformalConic -> {
                // Along the southern side and back along the northern one. One of them is only the tip.
                val steps = (2 * area.width).toInt()
                val ring = DoubleArray(4 * (steps + 1)) {
                    val point = it / 2
                    val along = (if (point <= steps) point else 2 * steps + 1 - point).toDouble() / steps
                    if (it % 2 == 0) area.minX + area.width * along else if (point <= steps) area.minY else area.maxY
                }
                val far = if (projection.isNorth) area.minY else area.maxY
                MapEdge(projection.forward(ring), DoubleArray(10) { if (it % 2 == 0) area.minX + area.width * (it + 1) / 10 else far })
            }
            else -> null
        }
    }

    /**
     * Fills an area on a map with an [edgeOfMap]. The outline is cut there after it is projected, and what
     * is left of it is joined along the edge.
     *
     * @param parts the outline and the holes as they would be on a map with a left and a right edge.
     * @param bandHole the ring that runs around a pole on the other side of the area, or -1.
     */
    private fun fillInside(
        edge: MapEdge, rings: List<DoubleArray>, parts: List<PointList>, bandHole: Int, style: ShapeStyle,
    ) {
        val clipper = EdgeClipper(edge)
        val outer = parts[0]
        val outerTurns = turns(rings[0])
        // Every ring gets the direction that has the inside of the area on its left.
        val isLeft = outer.signedArea() > 0
        clipper.addRing(unwrap(rings[0]), outerTurns, isLeft)
        if (bandHole >= 0) {
            val holeTurns = turns(rings[bandHole])
            clipper.addRing(unwrap(rings[bandHole]), holeTurns, if (holeTurns == outerTurns) !isLeft else isLeft)
        }
        for (i in 1 until parts.size) clipper.addRing(parts[i], 0, parts[i].signedArea() < 0)
        val areas = clipper.areas { longitude, latitude ->
            parts.indices.all { parts[it].contains(longitude, latitude) == (it == 0) }
        }
        for (area in areas) {
            inner.points.clear()
            val ends = IntArray(area.size)
            for ((i, ring) in area.withIndex()) {
                for (point in 0 until ring.size) inner.points.add(ring.x(point), ring.y(point))
                ends[i] = inner.points.size
            }
            fillPoints(ends, ends.size, style)
            if (clipper.isWhole) wholeRings = ends
        }
    }

    /** True if the ring, or a copy of it some turns further, has a place inside. */
    private fun PointList.contains(longitude: Double, latitude: Double): Boolean {
        val first = ceil((minX() - longitude) / 360.0).toInt()
        val last = floor((maxX() - longitude) / 360.0).toInt()
        return (first..last).any { hasInside(longitude + 360.0 * it, latitude) }
    }

    /** Cuts rings at the edge of the map (Weiler and Atherton 1977). */
    private inner class EdgeClipper(private val edge: MapEdge) :
        EdgeSplitter(projection, SHORT_EDGE_DEGREES, MAX_ERROR_METRES, longEdge) {
        /** Rings that don't touch the edge. */
        private val closed = ArrayList<PointList>()

        /** Pieces of rings, each from one place on the edge to another. */
        private val pieces = ArrayList<PointList>()

        /** Pieces of the current ring. */
        private val current = ArrayList<PointList>()

        /** True if the whole area can be seen. */
        var isWhole = true
            private set

        /**
         * Adds a ring that is given in degrees.
         *
         * @param turns how often it runs around a pole.
         * @param forwards false to turn it round.
         */
        fun addRing(ring: PointList, turns: Int, forwards: Boolean) {
            if (ring.size < 2) return
            val last = ring.size
            val places = DoubleArray(2 * last + 2)
            ring.values.copyInto(places, 0, 0, 2 * last)
            places[2 * last] = ring.x(0) + 360.0 * turns
            places[2 * last + 1] = ring.y(0)
            if (!forwards) {
                for (i in 0 until (last + 1) / 2) for (axis in 0..1) {
                    val other = 2 * (last - i) + axis
                    places[2 * i + axis] = places[other].also { places[other] = places[2 * i + axis] }
                }
            }
            val points = DoubleArray(places.size)
            projection.forward(places, 0, points, 0, last + 1)
            // Without a rounding error, the ring closes.
            points[2 * last] = points[0]
            points[2 * last + 1] = points[1]
            current.clear()
            for (i in 0 until last) {
                addDirectEdge(
                    places[2 * i], places[2 * i + 1], points[2 * i], points[2 * i + 1],
                    places[2 * i + 2], places[2 * i + 3], points[2 * i + 2], points[2 * i + 3],
                )
            }
            if (current.size == 1 && current[0].startsAtEndOf(current[0])) {
                closed += current[0].withoutLast()
                return
            }
            isWhole = false
            if (current.size > 1 && current[0].startsAtEndOf(current.last())) {
                val joined = current.removeAt(current.size - 1)
                for (i in 1 until current[0].size) joined.add(current[0].x(i), current[0].y(i))
                current[0] = joined
            }
            for (piece in current) {
                // Where such a small piece meets the edge is not certain enough to tell which way to follow it.
                if (!piece.isSmallerThan(SMALL_PIECE_METRES)) pieces += piece else if (piece.signedArea() > 0) closed += piece
            }
        }

        override fun add(x0: Double, y0: Double, x1: Double, y1: Double) {
            val piece = current.lastOrNull()
            if (piece != null && piece.x(piece.size - 1) == x0 && piece.y(piece.size - 1) == y0) {
                piece.add(x1, y1)
            } else {
                current += PointList().also {
                    it.add(x0, y0)
                    it.add(x1, y1)
                }
            }
        }

        private fun PointList.isSmallerThan(size: Double) =
            (1 until this.size).all { abs(x(it) - x(0)) < size && abs(y(it) - y(0)) < size }

        private fun PointList.startsAtEndOf(other: PointList) =
            x(0) == other.x(other.size - 1) && y(0) == other.y(other.size - 1)

        private fun PointList.withoutLast() = PointList(size).also { for (i in 0 until size - 1) it.add(x(i), y(i)) }

        /**
         * The areas that can be seen, each as an outline and its holes.
         *
         * @param isInside tells if a place, in degrees, belongs to the area.
         */
        fun areas(isInside: (Double, Double) -> Boolean): List<List<PointList>> {
            val outlines = ArrayList<PointList>()
            if (pieces.isNotEmpty()) {
                joinPieces(outlines)
            } else {
                // The edge of the map is then either all inside or all outside.
                if (edge.isInside(isInside)) {
                    isWhole = false
                    outlines += PointList().also { edge.follow(it, 0.0, edge.size.toDouble()) }
                }
            }
            closed.filterTo(outlines) { it.signedArea() > 0 }
            val sizes = outlines.map { it.signedArea() }
            val areas = outlines.map { arrayListOf(it) }
            for (hole in closed) {
                if (hole.signedArea() > 0) continue
                val around = outlines.indices.filter { outlines[it].hasInside(hole.x(0), hole.y(0)) }.minByOrNull { sizes[it] }
                if (around != null) areas[around] += hole
            }
            return areas
        }

        /** Follows the edge of the map from the end of each piece to the left, to where the next one starts. */
        private fun joinPieces(outlines: MutableList<PointList>) {
            val starts = DoubleArray(pieces.size) { edge.nearest(pieces[it].x(0), pieces[it].y(0)) }
            val size = edge.size.toDouble()
            val isUsed = BooleanArray(pieces.size)
            for (first in pieces.indices) {
                if (isUsed[first]) continue
                val outline = PointList()
                var piece = first
                while (!isUsed[piece]) {
                    isUsed[piece] = true
                    val points = pieces[piece]
                    for (i in 0 until points.size) outline.add(points.x(i), points.y(i))
                    val end = edge.nearest(points.x(points.size - 1), points.y(points.size - 1))
                    piece = pieces.indices.minBy { (starts[it] - end).mod(size) }
                    edge.follow(outline, end, end + (starts[piece] - end).mod(size))
                }
                outlines += outline
            }
        }
    }

    /**
     * Adds a triangle, given in projected metres. On the globe, long sides are cut in the middle until
     * they follow the ball. Triangles that share a side cut it at the same point.
     */
    private fun addTriangle(
        ax: Double, ay: Double, bx: Double, by: Double, cx: Double, cy: Double, color: Int, kind: Int, splits: Int,
    ) {
        if (splits > 0) {
            val ab = sideOnGlobe(ax, ay, bx, by)
            val bc = sideOnGlobe(bx, by, cx, cy)
            val ca = sideOnGlobe(cx, cy, ax, ay)
            val longest = maxOf(ab, bc, ca)
            if (longest > MAX_SIDE_METRES) {
                when (longest) {
                    ab -> split(ax, ay, bx, by, cx, cy, color, kind, splits)
                    bc -> split(bx, by, cx, cy, ax, ay, color, kind, splits)
                    else -> split(cx, cy, ax, ay, bx, by, color, kind, splits)
                }
                return
            }
        }
        // The leftmost corner comes first, because the shader picks the copy of the world by it.
        if (bx < ax && bx <= cx) return addTriangle(bx, by, cx, cy, ax, ay, color, kind, 0)
        if (cx < ax) return addTriangle(cx, cy, ax, ay, bx, by, color, kind, 0)
        widest = maxOf(widest, (maxOf(bx, cx) - ax) * grid.unitsPerMetre)
        addRecord(unitsX(ax), unitsY(ay), unitsX(bx), unitsY(by), unitsX(cx), unitsY(cy), 0, 0, color, kind, 0, 0)
    }

    /** Cuts the side from a to b. */
    private fun split(
        ax: Double, ay: Double, bx: Double, by: Double, cx: Double, cy: Double, color: Int, kind: Int, splits: Int,
    ) {
        val x = (ax + bx) / 2
        val y = (ay + by) / 2
        addTriangle(ax, ay, x, y, cx, cy, color, kind, splits - 1)
        addTriangle(x, y, bx, by, cx, cy, color, kind, splits - 1)
    }

    /** About how long a side is on the ball, and the same in both directions. */
    private fun sideOnGlobe(ax: Double, ay: Double, bx: Double, by: Double): Double {
        val share = cos((ay + by) / 2 / GlobeCamera.EARTH_RADIUS)
        // Close to a pole, a short way along a parallel can still bend a lot.
        return maxOf(abs(bx - ax) * maxOf(share, 0.1), abs(by - ay))
    }

    /** The outline of an area in projected metres, with extra points where edges bend. */
    private inner class InnerPoints : EdgeSplitter(projection, SHORT_EDGE_DEGREES, MAX_ERROR_METRES, longEdge) {
        val points = PointList()

        fun addRing(ring: PointList, shift: Double) {
            val lonLat = DoubleArray(ring.size * 2) { ring.values[it] + if (it % 2 == 0) shift else 0.0 }
            val projected = DoubleArray(lonLat.size)
            projection.forward(lonLat, 0, projected, 0, ring.size)
            for (i in 0 until ring.size) {
                val j = (i + 1) % ring.size
                addDirectEdge(
                    lonLat[2 * i], lonLat[2 * i + 1], projected[2 * i], projected[2 * i + 1],
                    lonLat[2 * j], lonLat[2 * j + 1], projected[2 * j], projected[2 * j + 1],
                )
            }
        }

        /** The first point of an edge is the last one of the edge before. */
        override fun add(x0: Double, y0: Double, x1: Double, y1: Double) = points.add(x1, y1)
    }

    /** The longitudes of a ring without jumps at 180. */
    private fun unwrap(ring: DoubleArray): PointList {
        val result = PointList(ring.size / 2 + 3)
        var x = ring[0]
        for (i in ring.indices step 2) {
            if (i > 0) x += degreesBetween(ring[i - 2], ring[i])
            result.add(x, ring[i + 1])
        }
        return result
    }

    /** How often a ring runs around a pole, positive towards the east. */
    private fun turns(ring: DoubleArray): Int {
        var sum = degreesBetween(ring[ring.size - 2], ring[0])
        for (i in 2 until ring.size step 2) sum += degreesBetween(ring[i - 2], ring[i])
        return round(sum / 360.0).toInt().sign
    }

    private fun followGreatCircles(ring: DoubleArray, closed: Boolean): DoubleArray {
        val points = ring.size / 2
        val result = PointList(points * 2)
        val place = DoubleArray(2)
        for (i in 0 until points) {
            result.add(ring[2 * i], ring[2 * i + 1])
            if (i == points - 1 && !closed) break
            val to = (i + 1) % points
            val way = Geodesic.between(ring[2 * i], ring[2 * i + 1], ring[2 * to], ring[2 * to + 1])
            val steps = ceil(way.distance / GREAT_CIRCLE_STEP).toInt().coerceAtMost(500)
            for (step in 1 until steps) {
                Geodesic.destination(ring[2 * i], ring[2 * i + 1], way.bearing, way.distance * step / steps, place)
                result.add(place[0], place[1])
            }
        }
        return result.values.copyOf(result.size * 2)
    }

    private fun unitsX(x: Double): Int = WorldGrid.wrap(grid.toUnitsX(x))

    /** The top edge of the map is just out of range, and must not come out at the bottom. */
    private fun unitsY(y: Double): Int = round(grid.toUnitsY(y)).toInt()

    private fun addRecord(
        ax: Int, ay: Int, bx: Int, by: Int, cx: Int, cy: Int, dx: Int, dy: Int,
        color: Int, kind: Int, width: Int, distance: Int,
    ) {
        if ((count + 1) * RECORD_SIZE > records.size) records = records.copyOf(records.size * 2)
        val at = count++ * RECORD_SIZE
        records[at] = ax
        records[at + 1] = ay
        records[at + 2] = bx
        records[at + 3] = by
        records[at + 4] = cx
        records[at + 5] = cy
        records[at + 6] = dx
        records[at + 7] = dy
        records[at + COLOR] = color
        records[at + KIND] = kind
        records[at + WIDTH] = width
        records[at + DISTANCE] = distance
    }

    companion object {
        /**
         * Four points, colour, kind, the width as a float, and the way along the line before this
         * piece in grid units. The points are the corners of a triangle, or both ends of a line piece, the point
         * before it and the point after it, or a point behind the tip of an arrow and the tip.
         */
        const val RECORD_SIZE = 12
        const val COLOR = 8
        const val KIND = 9
        const val WIDTH = 10
        const val DISTANCE = 11

        const val TRIANGLE = 0
        const val LINE = 1
        const val ARROW = 2
        const val TYPE_MASK = 3
        const val STYLE_SHIFT = 2
        const val STYLE_MASK = 15
        const val START_ARROW = 64
        const val END_ARROW = 128
        const val HAS_PREVIOUS = 256
        const val HAS_NEXT = 512

        private const val SHORT_EDGE_DEGREES = 0.05
        private const val MAX_ERROR_METRES = 5.0
        private const val MAX_FILL_DEGREES = 120.0
        private const val SMALL_PIECE_METRES = 10_000.0
        private const val GREAT_CIRCLE_STEP = 20_000.0
        private const val GLOBE_EDGE_DEGREES = 0.15

        /** Longest side of a triangle on the globe, about three degrees, and how often one may be cut. */
        private const val MAX_SIDE_METRES = 333_000.0
        private const val MOST_SPLITS = 16

        /** Red first in memory. */
        fun toColor(rgb: Int, opacity: Float): Int = ((opacity.coerceIn(0f, 1f) * 255f + 0.5f).toInt() shl 24) or
            ((rgb and 0xFF) shl 16) or (rgb and 0xFF00) or ((rgb shr 16) and 0xFF)
    }
}

/**
 * The edge of a map, as a ring of points in projected metres. A position on it is the number of a point,
 * plus the part of the way to the next one.
 *
 * @param places longitude and latitude of five places on it, far from each other.
 */
private class MapEdge(private val ring: DoubleArray, private val places: DoubleArray) {
    val size: Int = ring.size / 2

    /**
     * True if most of the edge belongs to an area whose outline doesn't cross it. One place is not enough,
     * because a corner of the area that just reaches over the edge can go unnoticed.
     */
    fun isInside(area: (Double, Double) -> Boolean): Boolean =
        (0 until places.size / 2).count { area(places[2 * it], places[2 * it + 1]) } > places.size / 4

    /** The position next to a point. */
    fun nearest(x: Double, y: Double): Double {
        var best = 0.0
        var bestDistance = Double.POSITIVE_INFINITY
        for (i in 0 until size) {
            val j = (i + 1) % size
            val alongX = ring[2 * j] - ring[2 * i]
            val alongY = ring[2 * j + 1] - ring[2 * i + 1]
            val toX = x - ring[2 * i]
            val toY = y - ring[2 * i + 1]
            val square = alongX * alongX + alongY * alongY
            val part = if (square == 0.0) 0.0 else ((toX * alongX + toY * alongY) / square).coerceIn(0.0, 1.0)
            val offX = toX - part * alongX
            val offY = toY - part * alongY
            val distance = offX * offX + offY * offY
            if (distance < bestDistance) {
                bestDistance = distance
                best = i + part
            }
        }
        return best
    }

    /** Adds the points from one position to a higher one, which can be past the end of the ring. */
    fun follow(points: PointList, from: Double, to: Double) {
        add(points, from)
        for (i in floor(from).toInt() + 1 until ceil(to).toInt()) add(points, i.toDouble())
        add(points, to)
    }

    private fun add(points: PointList, position: Double) {
        val whole = floor(position)
        val part = position - whole
        val i = whole.toInt() % size
        val j = (i + 1) % size
        val x = ring[2 * i] + (ring[2 * j] - ring[2 * i]) * part
        val y = ring[2 * i + 1] + (ring[2 * j + 1] - ring[2 * i + 1]) * part
        // At the tip of a fan, many positions are the same point.
        val last = points.size - 1
        if (last < 0 || points.x(last) != x || points.y(last) != y) points.add(x, y)
    }
}

/** A list of `x, y` pairs that grows. */
internal class PointList(expected: Int = 32) {
    var values = DoubleArray(maxOf(expected, 4) * 2)
        private set
    var size = 0
        private set

    fun x(i: Int): Double = values[2 * i]
    fun y(i: Int): Double = values[2 * i + 1]

    fun add(x: Double, y: Double) {
        if (size * 2 == values.size) values = values.copyOf(size * 4)
        values[2 * size] = x
        values[2 * size + 1] = y
        size++
    }

    fun clear() {
        size = 0
    }

    fun shiftX(by: Double) {
        if (by != 0.0) for (i in 0 until size) values[2 * i] += by
    }

    fun minX(): Double = (0 until size).minOf { x(it) }
    fun maxX(): Double = (0 until size).maxOf { x(it) }

    /** The area inside this ring, or minus that if it runs clockwise. */
    fun signedArea(): Double {
        var sum = 0.0
        for (i in 0 until size) {
            val j = if (i == 0) size - 1 else i - 1
            sum += (x(j) - x(0)) * (y(i) - y(0)) - (x(i) - x(0)) * (y(j) - y(0))
        }
        return sum / 2
    }

    /** True if a point lies inside this ring. */
    fun hasInside(x: Double, y: Double): Boolean {
        var isInside = false
        for (i in 0 until size) {
            val j = if (i == 0) size - 1 else i - 1
            if ((y(i) > y) != (y(j) > y) && x < x(j) + (x(i) - x(j)) * (y - y(j)) / (y(i) - y(j))) isInside = !isInside
        }
        return isInside
    }

    /**
     * The part of this ring on one side of a line (Sutherland and Hodgman 1974). Parts that fall
     * apart stay joined by edges along the line, which have no area.
     */
    fun clip(axis: Int, limit: Double, keepAbove: Boolean): PointList {
        fun isKept(i: Int) = if (keepAbove) values[2 * i + axis] >= limit else values[2 * i + axis] <= limit
        if ((0 until size).all(::isKept)) return this
        val result = PointList(size + 4)
        for (i in 0 until size) {
            val j = if (i == 0) size - 1 else i - 1
            if (isKept(i) != isKept(j)) {
                val part = (limit - values[2 * j + axis]) / (values[2 * i + axis] - values[2 * j + axis])
                val other = values[2 * j + 1 - axis] + (values[2 * i + 1 - axis] - values[2 * j + 1 - axis]) * part
                if (axis == 0) result.add(limit, other) else result.add(other, limit)
            }
            if (isKept(i)) result.add(x(i), y(i))
        }
        return result
    }
}
