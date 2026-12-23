package aob.gis.map

import aob.gis.projection.Geodesic
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin
import kotlin.math.tan

/**
 * The place and size of a [Shape] on the earth. Positions are longitude and latitude in degrees,
 * and sizes are metres on the ground, so a shape means the same in every projection.
 *
 * Forms never change, and arrays given to them must not be changed afterwards.
 */
public sealed class ShapeForm {
    /** True if the form has an inside that can be filled. */
    public abstract val isArea: Boolean

    /** Where the text goes, as longitude and latitude. */
    public abstract val center: DoubleArray

    /**
     * The outline as `longitude, latitude` pairs. For an area, the first ring is the outer one, the
     * others are holes, and the last point of a ring does not repeat the first.
     */
    public fun rings(): List<DoubleArray> = outline ?: findRings().also { outline = it }

    /** Kept, because working it out takes longer than drawing it. */
    private var outline: List<DoubleArray>? = null

    protected abstract fun findRings(): List<DoubleArray>

    /** The same form somewhere else, so that [from] comes to lie at [to]. Its size does not change. */
    public abstract fun moved(from: DoubleArray, to: DoubleArray): ShapeForm

    internal companion object {
        /** Larger forms could contain both poles, which has no clear inside. */
        const val MAX_RADIUS = 10_000_000.0

        fun checkPoints(points: DoubleArray, atLeast: Int) {
            require(points.size % 2 == 0) { "Points are pairs of longitude and latitude" }
            require(points.size >= 2 * atLeast) { "This form needs $atLeast points, but got ${points.size / 2}" }
            for (value in points) require(value.isFinite()) { "A point is not a number" }
        }

        fun checkRadius(radius: Double) =
            require(radius > 0.0 && radius <= MAX_RADIUS) { "A radius must be above 0 and at most 10,000 km, but was $radius" }

        fun movePoints(points: DoubleArray, from: DoubleArray, to: DoubleArray): DoubleArray {
            val result = DoubleArray(points.size)
            for (i in 0 until points.size / 2) {
                val way = Geodesic.between(from[0], from[1], points[2 * i], points[2 * i + 1])
                Geodesic.destination(to[0], to[1], way.bearing, way.distance, result, i)
            }
            return result
        }

        /** Turns places given as metres to the right and up of a centre into longitude and latitude. */
        fun fromPlane(center: DoubleArray, rotation: Double, plane: DoubleArray): DoubleArray {
            val result = DoubleArray(plane.size)
            for (i in 0 until plane.size / 2) {
                val x = plane[2 * i]
                val y = plane[2 * i + 1]
                Geodesic.destination(center[0], center[1], rotation + atan2(x, y) * 180.0 / PI, hypot(x, y), result, i)
            }
            return result
        }
    }
}

/** One position, drawn as a dot that is as wide as the line of its style. */
public class PointForm(public val longitude: Double, public val latitude: Double) : ShapeForm() {
    init {
        require(longitude.isFinite() && latitude.isFinite()) { "A point is not a number" }
    }

    override val isArea: Boolean get() = false
    override val center: DoubleArray get() = doubleArrayOf(longitude, latitude)
    override fun findRings(): List<DoubleArray> = listOf(center)
    override fun moved(from: DoubleArray, to: DoubleArray): PointForm =
        movePoints(center, from, to).let { PointForm(it[0], it[1]) }
}

/** A line through two or more points, given as `longitude, latitude` pairs. */
public class LineForm(public val points: DoubleArray) : ShapeForm() {
    init {
        checkPoints(points, 2)
    }

    override val isArea: Boolean get() = false
    override val center: DoubleArray get() = middleOfLine(points)
    override fun findRings(): List<DoubleArray> = listOf(points)
    override fun moved(from: DoubleArray, to: DoubleArray): LineForm = LineForm(movePoints(points, from, to))
}

/**
 * An area with straight edges, and holes if there are any.
 *
 * If the outline runs around a pole, the inside is the side with the nearer pole. An outline that
 * crosses itself is allowed, but which of its parts are filled is not defined.
 *
 * @param rings the outline, then the holes, each as `longitude, latitude` pairs. A last point that
 * repeats the first is left out.
 */
public class PolygonForm(rings: List<DoubleArray>) : ShapeForm() {
    public constructor(vararg points: Double) : this(listOf(points))

    private val open = rings.map { ring ->
        checkPoints(ring, 3)
        val last = ring.size - 2
        val repeats = ring[0] == ring[last] && ring[1] == ring[last + 1] && ring.size > 6
        if (repeats) ring.copyOf(last) else ring
    }

    init {
        require(rings.isNotEmpty()) { "A polygon needs an outline" }
    }

    override val isArea: Boolean get() = true
    override val center: DoubleArray get() = middleOfArea(open[0])
    override fun findRings(): List<DoubleArray> = open
    override fun moved(from: DoubleArray, to: DoubleArray): PolygonForm = PolygonForm(open.map { movePoints(it, from, to) })
}

/**
 * A rectangle around a centre.
 *
 * @param width metres from side to side.
 * @param height metres from bottom to top.
 * @param rotation degrees clockwise from north.
 */
public class RectangleForm(
    public val longitude: Double,
    public val latitude: Double,
    public val width: Double,
    public val height: Double,
    public val rotation: Double = 0.0,
) : ShapeForm() {
    init {
        checkRadius(hypot(width, height) / 2)
        require(width >= 0 && height >= 0) { "A rectangle cannot have a negative size" }
    }

    override val isArea: Boolean get() = true
    override val center: DoubleArray get() = doubleArrayOf(longitude, latitude)

    override fun findRings(): List<DoubleArray> {
        // A straight edge in the plane bends on the map, but only large rectangles show it.
        val steps = ceil(hypot(width, height) / 100_000.0).toInt().coerceIn(1, 32)
        val plane = DoubleArray(steps * 8)
        val corners = doubleArrayOf(-1.0, -1.0, -1.0, 1.0, 1.0, 1.0, 1.0, -1.0, -1.0, -1.0)
        for (i in 0 until steps * 4) {
            val corner = i / steps
            val part = (i % steps).toDouble() / steps
            for (axis in 0..1) {
                val from = corners[2 * corner + axis]
                val to = corners[2 * corner + 2 + axis]
                plane[2 * i + axis] = (from + (to - from) * part) * (if (axis == 0) width else height) / 2
            }
        }
        return listOf(fromPlane(center, rotation, plane))
    }

    override fun moved(from: DoubleArray, to: DoubleArray): RectangleForm =
        movePoints(center, from, to).let { RectangleForm(it[0], it[1], width, height, rotation) }

    public companion object {
        /** The rectangle with these two opposite corners. */
        public fun between(
            fromLongitude: Double, fromLatitude: Double, toLongitude: Double, toLatitude: Double, rotation: Double = 0.0,
        ): RectangleForm {
            val way = Geodesic.between(fromLongitude, fromLatitude, toLongitude, toLatitude)
            val middle = DoubleArray(2)
            Geodesic.destination(fromLongitude, fromLatitude, way.bearing, way.distance / 2, middle)
            val direction = (Geodesic.between(middle[0], middle[1], toLongitude, toLatitude).bearing - rotation) * PI / 180
            return RectangleForm(
                middle[0], middle[1], abs(way.distance * sin(direction)), abs(way.distance * cos(direction)), rotation,
            )
        }
    }
}

/**
 * An ellipse, or a circle if both radii are the same.
 *
 * @param radiusX metres from the centre to the side.
 * @param radiusY metres from the centre to the top.
 * @param rotation degrees clockwise from north.
 */
public class EllipseForm(
    public val longitude: Double,
    public val latitude: Double,
    public val radiusX: Double,
    public val radiusY: Double = radiusX,
    public val rotation: Double = 0.0,
) : ShapeForm() {
    init {
        checkRadius(radiusX)
        checkRadius(radiusY)
    }

    public val isCircle: Boolean get() = radiusX == radiusY
    override val isArea: Boolean get() = true
    override val center: DoubleArray get() = doubleArrayOf(longitude, latitude)

    override fun findRings(): List<DoubleArray> {
        val plane = DoubleArray(CIRCLE_STEPS * 2)
        for (i in 0 until CIRCLE_STEPS) {
            val angle = 2 * PI * i / CIRCLE_STEPS
            plane[2 * i] = radiusX * sin(angle)
            plane[2 * i + 1] = radiusY * cos(angle)
        }
        return listOf(fromPlane(center, rotation, plane))
    }

    override fun moved(from: DoubleArray, to: DoubleArray): EllipseForm =
        movePoints(center, from, to).let { EllipseForm(it[0], it[1], radiusX, radiusY, rotation) }
}

/**
 * A part of a circle, such as the range and direction of a sensor. With an inner radius it is a
 * band, and with a [sweep] of 360 it is a full ring.
 *
 * @param startBearing direction of the first side, in degrees clockwise from north.
 * @param sweep degrees clockwise from the first side to the second, above 0 and at most 360.
 */
public class SectorForm(
    public val longitude: Double,
    public val latitude: Double,
    public val innerRadius: Double,
    public val outerRadius: Double,
    public val startBearing: Double,
    public val sweep: Double,
) : ShapeForm() {
    init {
        checkRadius(outerRadius)
        require(innerRadius >= 0 && innerRadius < outerRadius) { "The inner radius must be smaller than the outer one" }
        require(sweep > 0 && sweep <= 360) { "A sweep must be above 0 and at most 360 degrees, but was $sweep" }
    }

    override val isArea: Boolean get() = true

    override val center: DoubleArray
        get() = if (sweep == 360.0) {
            doubleArrayOf(longitude, latitude)
        } else {
            DoubleArray(2).also {
                val radius = (innerRadius + outerRadius) / 2
                Geodesic.destination(longitude, latitude, startBearing + sweep / 2, radius, it)
            }
        }

    override fun findRings(): List<DoubleArray> {
        if (sweep == 360.0) {
            val outer = arc(outerRadius, CIRCLE_STEPS, false)
            return if (innerRadius == 0.0) listOf(outer) else listOf(outer, arc(innerRadius, CIRCLE_STEPS, false))
        }
        val steps = ceil(sweep / 360 * CIRCLE_STEPS).toInt() + 1
        val inner = if (innerRadius == 0.0) doubleArrayOf(longitude, latitude) else arc(innerRadius, steps, true)
        return listOf(
            arc(outerRadius, steps, false) + side(startBearing + sweep, outerRadius, innerRadius) +
                inner + side(startBearing, innerRadius, outerRadius),
        )
    }

    /** Points between the ends of a straight side, which bends on the map if it is long. */
    private fun side(bearing: Double, from: Double, to: Double): DoubleArray {
        val steps = ceil(abs(to - from) / 100_000.0).toInt().coerceIn(1, 32)
        val result = DoubleArray((steps - 1) * 2)
        for (i in 1 until steps) {
            Geodesic.destination(longitude, latitude, bearing, from + (to - from) * i / steps, result, i - 1)
        }
        return result
    }

    /** A full circle leaves out its last point. */
    private fun arc(radius: Double, points: Int, backwards: Boolean): DoubleArray {
        val result = DoubleArray(points * 2)
        val steps = if (sweep == 360.0) points else points - 1
        for (i in 0 until points) {
            val part = (if (backwards) points - 1 - i else i).toDouble() / steps
            Geodesic.destination(longitude, latitude, startBearing + sweep * part, radius, result, i)
        }
        return result
    }

    override fun moved(from: DoubleArray, to: DoubleArray): SectorForm =
        movePoints(doubleArrayOf(longitude, latitude), from, to)
            .let { SectorForm(it[0], it[1], innerRadius, outerRadius, startBearing, sweep) }
}

/**
 * A strip of the same width along a line, such as an air corridor. Its bends are round.
 *
 * @param points the line in the middle, as `longitude, latitude` pairs.
 * @param width metres from side to side.
 */
public class CorridorForm(public val points: DoubleArray, public val width: Double) : ShapeForm() {
    init {
        checkPoints(points, 2)
        checkRadius(width / 2)
    }

    override val isArea: Boolean get() = true
    override val center: DoubleArray get() = middleOfLine(points)

    override fun findRings(): List<DoubleArray> {
        val line = withoutRepeats(points)
        val count = line.size / 2
        if (count < 2) return listOf(points)
        val ways = Array(count - 1) { Geodesic.between(line[2 * it], line[2 * it + 1], line[2 * it + 2], line[2 * it + 3]) }
        // The direction of an edge differs a little between its two ends, because north turns.
        val arrivals = DoubleArray(count - 1) {
            Geodesic.between(line[2 * it + 2], line[2 * it + 3], line[2 * it], line[2 * it + 1]).bearing + 180.0
        }
        val right = ArrayList<Double>()
        val left = ArrayList<Double>()
        val place = DoubleArray(2)
        fun add(side: ArrayList<Double>, i: Int, bearing: Double, distance: Double) {
            Geodesic.destination(line[2 * i], line[2 * i + 1], bearing, distance, place)
            side += place[0]
            side += place[1]
        }
        add(right, 0, ways[0].bearing + 90, width / 2)
        add(left, 0, ways[0].bearing - 90, width / 2)
        for (i in 1 until count - 1) {
            // Positive if the line turns to the right.
            val turn = degreesBetween(arrivals[i - 1], ways[i].bearing)
            val inner = if (turn > 0) right else left
            val outer = if (turn > 0) left else right
            val sideways = if (turn > 0) -90.0 else 90.0
            val steps = ceil(abs(turn) / BEND_STEP).toInt()
            if (steps == 0) {
                add(outer, i, arrivals[i - 1] + sideways, width / 2)
            } else {
                for (step in 0..steps) add(outer, i, arrivals[i - 1] + sideways + turn * step / steps, width / 2)
            }
            // Where the two inner sides meet, unless an edge is too short to reach that far.
            val half = abs(turn) / 2 * PI / 180
            if (width / 2 * tan(half) < minOf(ways[i - 1].distance, ways[i].distance)) {
                add(inner, i, arrivals[i - 1] - sideways + turn / 2, width / 2 / cos(half))
            } else {
                add(inner, i, arrivals[i - 1] - sideways, width / 2)
                add(inner, i, ways[i].bearing - sideways, width / 2)
            }
        }
        add(right, count - 1, arrivals[count - 2] + 90, width / 2)
        add(left, count - 1, arrivals[count - 2] - 90, width / 2)
        val ring = DoubleArray(right.size + left.size)
        for (i in right.indices) ring[i] = right[i]
        for (i in 0 until left.size / 2) {
            ring[right.size + 2 * i] = left[left.size - 2 * i - 2]
            ring[right.size + 2 * i + 1] = left[left.size - 2 * i - 1]
        }
        return listOf(ring)
    }

    override fun moved(from: DoubleArray, to: DoubleArray): CorridorForm = CorridorForm(movePoints(points, from, to), width)

    private companion object {
        const val BEND_STEP = 12.0

        fun withoutRepeats(points: DoubleArray): DoubleArray {
            val result = DoubleArray(points.size)
            var size = 0
            for (i in points.indices step 2) {
                if (size > 0 && result[size - 2] == points[i] && result[size - 1] == points[i + 1]) continue
                result[size++] = points[i]
                result[size++] = points[i + 1]
            }
            return result.copyOf(size)
        }
    }
}

/** A circle this fine is off by less than one pixel until its radius is wider than a screen. */
private const val CIRCLE_STEPS = 128

/** From one direction to another, between -180 and 180. */
internal fun degreesBetween(from: Double, to: Double): Double {
    val turn = (to - from) % 360.0
    return if (turn > 180.0) turn - 360.0 else if (turn < -180.0) turn + 360.0 else turn
}

/** The place half way along a line. */
private fun middleOfLine(points: DoubleArray): DoubleArray {
    val lengths = DoubleArray(points.size / 2 - 1) {
        hypot(
            degreesBetween(points[2 * it], points[2 * it + 2]) * cos(points[2 * it + 1] * PI / 180),
            points[2 * it + 3] - points[2 * it + 1],
        )
    }
    var rest = lengths.sum() / 2
    for (i in lengths.indices) {
        if (rest <= lengths[i] && lengths[i] > 0) {
            val part = rest / lengths[i]
            return doubleArrayOf(
                points[2 * i] + degreesBetween(points[2 * i], points[2 * i + 2]) * part,
                points[2 * i + 1] + (points[2 * i + 3] - points[2 * i + 1]) * part,
            )
        }
        rest -= lengths[i]
    }
    return doubleArrayOf(points[0], points[1])
}

/**
 * The centre of gravity of a ring. If that lies outside, as in a horseshoe, it is the middle of the
 * widest part at the same latitude.
 */
private fun middleOfArea(ring: DoubleArray): DoubleArray {
    val count = ring.size / 2
    val x = DoubleArray(count)
    for (i in 1 until count) x[i] = x[i - 1] + degreesBetween(ring[2 * i - 2], ring[2 * i])
    var area = 0.0
    var sumX = 0.0
    var sumY = 0.0
    val y0 = ring[1]
    for (i in 0 until count) {
        val j = (i + 1) % count
        val yi = ring[2 * i + 1] - y0
        val yj = ring[2 * j + 1] - y0
        val cross = x[i] * yj - x[j] * yi
        area += cross
        sumX += (x[i] + x[j]) * cross
        sumY += (yi + yj) * cross
    }
    if (abs(area) < 1e-18) return doubleArrayOf(ring[0], ring[1])
    val y = y0 + sumY / (3 * area)
    val crossings = ArrayList<Double>()
    for (i in 0 until count) {
        val j = (i + 1) % count
        val yi = ring[2 * i + 1]
        val yj = ring[2 * j + 1]
        if ((yi > y) != (yj > y)) crossings += x[i] + (y - yi) / (yj - yi) * (x[j] - x[i])
    }
    crossings.sort()
    var center = sumX / (3 * area)
    val pairs = crossings.indices.filter { it % 2 == 0 && it + 1 < crossings.size }
    if (pairs.isNotEmpty() && pairs.none { center > crossings[it] && center < crossings[it + 1] }) {
        val widest = pairs.maxBy { crossings[it + 1] - crossings[it] }
        center = (crossings[widest] + crossings[widest + 1]) / 2
    }
    return doubleArrayOf(ring[0] + center, y)
}
