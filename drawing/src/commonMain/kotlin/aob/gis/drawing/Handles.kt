package aob.gis.drawing

import aob.gis.map.CorridorForm
import aob.gis.map.EllipseForm
import aob.gis.map.LineForm
import aob.gis.map.PointForm
import aob.gis.map.PolygonForm
import aob.gis.map.RectangleForm
import aob.gis.map.SectorForm
import aob.gis.map.ShapeForm
import aob.gis.projection.Geodesic
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

/** The largest radius that the forms accept. */
internal const val MAX_RADIUS = 10_000_000.0

/** A place on a selected shape that the user can drag. */
internal sealed class Handle(val longitude: Double, val latitude: Double) {
    /** A point of a line or a ring. */
    class Vertex(longitude: Double, latitude: Double, val ring: Int, val point: Int) : Handle(longitude, latitude)

    /** The middle of an edge, which becomes a new point after [point]. */
    class Middle(
        longitude: Double, latitude: Double, val ring: Int, val point: Int, val fromLongitude: Double, val fromLatitude: Double,
    ) : Handle(longitude, latitude)

    /** A corner of a rectangle, each -1 or 1. */
    class Corner(longitude: Double, latitude: Double, val x: Int, val y: Int) : Handle(longitude, latitude)

    /** A side of an ellipse or the edge of a circle. */
    class Radius(longitude: Double, latitude: Double, val isX: Boolean) : Handle(longitude, latitude)

    /** The inner or outer end of a side of a sector. */
    class Side(longitude: Double, latitude: Double, val isStart: Boolean, val isInner: Boolean) : Handle(longitude, latitude)

    class Rotation(longitude: Double, latitude: Double, val fromLongitude: Double, val fromLatitude: Double) :
        Handle(longitude, latitude)

    /** The side of a corridor. */
    class Width(longitude: Double, latitude: Double) : Handle(longitude, latitude)
}

/** @param rotationOffset metres between a shape and its handle for turning it. */
internal fun handlesOf(form: ShapeForm, rotationOffset: Double): List<Handle> = when (form) {
    is PointForm -> listOf(Handle.Vertex(form.longitude, form.latitude, 0, 0))
    is LineForm -> pointHandles(listOf(form.points), closed = false)
    is PolygonForm -> pointHandles(form.rings(), closed = true)
    is CorridorForm -> {
        val way = Geodesic.between(form.points[0], form.points[1], form.points[2], form.points[3])
        val middle = destination(form.points[0], form.points[1], way.bearing, way.distance / 2)
        val direction = Geodesic.between(middle[0], middle[1], form.points[2], form.points[3]).bearing
        val side = destination(middle[0], middle[1], direction + 90, form.width / 2)
        pointHandles(listOf(form.points), closed = false) + Handle.Width(side[0], side[1])
    }
    is RectangleForm -> {
        fun at(x: Double, y: Double) = fromCenter(form.longitude, form.latitude, form.rotation, x, y)
        val corners = listOf(-1 to -1, -1 to 1, 1 to 1, 1 to -1).map { (x, y) ->
            at(x * form.width / 2, y * form.height / 2).let { Handle.Corner(it[0], it[1], x, y) }
        }
        val top = at(0.0, form.height / 2)
        val above = at(0.0, minOf(form.height / 2 + rotationOffset, MAX_RADIUS))
        corners + Handle.Rotation(above[0], above[1], top[0], top[1])
    }
    is EllipseForm -> {
        fun at(x: Double, y: Double) = fromCenter(form.longitude, form.latitude, form.rotation, x, y)
        val right = at(form.radiusX, 0.0)
        val left = at(-form.radiusX, 0.0)
        val top = at(0.0, form.radiusY)
        val bottom = at(0.0, -form.radiusY)
        val sides = listOf(
            Handle.Radius(right[0], right[1], true), Handle.Radius(left[0], left[1], true),
            Handle.Radius(top[0], top[1], false), Handle.Radius(bottom[0], bottom[1], false),
        )
        if (form.isCircle) sides else {
            val above = at(0.0, minOf(form.radiusY + rotationOffset, MAX_RADIUS))
            sides + Handle.Rotation(above[0], above[1], top[0], top[1])
        }
    }
    is SectorForm -> buildList {
        fun add(isStart: Boolean, isInner: Boolean) {
            val bearing = form.startBearing + if (isStart) 0.0 else form.sweep
            val place = destination(form.longitude, form.latitude, bearing, if (isInner) form.innerRadius else form.outerRadius)
            add(Handle.Side(place[0], place[1], isStart, isInner))
        }
        add(isStart = true, isInner = false)
        if (form.sweep < 360) add(isStart = false, isInner = false)
        // With no inner radius this handle lies on the centre, and pulls the inner radius out.
        add(isStart = true, isInner = true)
    }
}

private fun pointHandles(rings: List<DoubleArray>, closed: Boolean): List<Handle> {
    val handles = ArrayList<Handle>()
    for ((number, ring) in rings.withIndex()) {
        for (i in 0 until ring.size / 2) handles += Handle.Vertex(ring[2 * i], ring[2 * i + 1], number, i)
    }
    for ((number, ring) in rings.withIndex()) {
        val count = ring.size / 2
        for (i in 0 until if (closed) count else count - 1) {
            val next = (i + 1) % count
            val turn = shortWay(ring[2 * next] - ring[2 * i])
            handles += Handle.Middle(
                shortWay(ring[2 * i] + turn / 2), (ring[2 * i + 1] + ring[2 * next + 1]) / 2, number, i, ring[2 * i], ring[2 * i + 1],
            )
        }
    }
    return handles
}

/** The form after a handle was dragged to [to]. @param least the smallest size, in metres. */
internal fun dragHandle(form: ShapeForm, handle: Handle, to: DoubleArray, least: Double): ShapeForm = when (handle) {
    is Handle.Vertex -> withPoints(form, handle.ring) { it.copyOf().also { ring -> to.copyInto(ring, 2 * handle.point) } }
    is Handle.Middle -> withPoints(form, handle.ring) {
        val at = 2 * handle.point + 2
        it.copyOfRange(0, at) + to + it.copyOfRange(at, it.size)
    }
    is Handle.Corner -> {
        form as RectangleForm
        // The opposite corner stays where it is.
        val opposite = fromCenter(
            form.longitude, form.latitude, form.rotation, -handle.x * form.width / 2, -handle.y * form.height / 2,
        )
        if (Geodesic.between(opposite[0], opposite[1], to[0], to[1]).distance > 2 * MAX_RADIUS) form
        else RectangleForm.between(opposite[0], opposite[1], to[0], to[1], form.rotation)
    }
    is Handle.Radius -> {
        form as EllipseForm
        val radius = Geodesic.between(form.longitude, form.latitude, to[0], to[1]).distance.coerceIn(least, MAX_RADIUS)
        when {
            form.isCircle -> EllipseForm(form.longitude, form.latitude, radius)
            handle.isX -> EllipseForm(form.longitude, form.latitude, radius, form.radiusY, form.rotation)
            else -> EllipseForm(form.longitude, form.latitude, form.radiusX, radius, form.rotation)
        }
    }
    is Handle.Side -> dragSide(form as SectorForm, handle, to, least)
    is Handle.Rotation -> {
        val center = if (form is RectangleForm) form.center else (form as EllipseForm).center
        val bearing = Geodesic.between(center[0], center[1], to[0], to[1]).bearing
        when (form) {
            is RectangleForm -> RectangleForm(form.longitude, form.latitude, form.width, form.height, bearing)
            is EllipseForm -> EllipseForm(form.longitude, form.latitude, form.radiusX, form.radiusY, bearing)
            else -> form
        }
    }
    is Handle.Width -> {
        form as CorridorForm
        val way = Geodesic.between(form.points[0], form.points[1], to[0], to[1])
        val direction = Geodesic.between(form.points[0], form.points[1], form.points[2], form.points[3]).bearing
        CorridorForm(form.points, (2 * abs(way.distance * sin((way.bearing - direction) * PI / 180))).coerceIn(least, 2 * MAX_RADIUS))
    }
}

private fun dragSide(form: SectorForm, handle: Handle.Side, to: DoubleArray, least: Double): SectorForm {
    val way = Geodesic.between(form.longitude, form.latitude, to[0], to[1])
    var inner = form.innerRadius
    var outer = form.outerRadius
    if (handle.isInner) {
        // Close to the centre it snaps to having no inner radius.
        inner = way.distance.coerceAtMost(outer - minOf(least, outer / 2)).let { if (it < 6 * least) 0.0 else it }
    } else {
        outer = way.distance.coerceIn(minOf(inner + least, MAX_RADIUS), MAX_RADIUS)
    }
    if (handle.isInner || form.sweep == 360.0) {
        return SectorForm(form.longitude, form.latitude, inner, outer, form.startBearing, form.sweep)
    }
    val end = form.startBearing + form.sweep
    return if (handle.isStart) {
        SectorForm(form.longitude, form.latitude, inner, outer, way.bearing, sweep(way.bearing, end))
    } else {
        SectorForm(form.longitude, form.latitude, inner, outer, form.startBearing, sweep(form.startBearing, way.bearing))
    }
}

/** Less than 360, because a full ring has no sides to drag back. */
private fun sweep(from: Double, to: Double): Double = (to - from).mod(360.0).coerceIn(0.5, 359.5)

/** Null if the form would have too few points, or has no single points. */
internal fun withoutPoint(form: ShapeForm, handle: Handle.Vertex): ShapeForm? {
    fun shorter(ring: DoubleArray) = ring.copyOfRange(0, 2 * handle.point) + ring.copyOfRange(2 * handle.point + 2, ring.size)
    return when (form) {
        is LineForm -> if (form.points.size > 4) LineForm(shorter(form.points)) else null
        is CorridorForm -> if (form.points.size > 4) CorridorForm(shorter(form.points), form.width) else null
        is PolygonForm -> {
            val rings = form.rings()
            when {
                rings[handle.ring].size > 6 -> withPoints(form, handle.ring, ::shorter)
                // A hole that is too small goes away.
                handle.ring > 0 -> PolygonForm(rings.filterIndexed { i, _ -> i != handle.ring })
                else -> null
            }
        }
        else -> null
    }
}

private fun withPoints(form: ShapeForm, ring: Int, change: (DoubleArray) -> DoubleArray): ShapeForm = when (form) {
    is PointForm -> change(form.center).let { PointForm(it[0], it[1]) }
    is LineForm -> LineForm(change(form.points))
    is CorridorForm -> CorridorForm(change(form.points), form.width)
    is PolygonForm -> PolygonForm(form.rings().mapIndexed { i, points -> if (i == ring) change(points) else points })
    else -> form
}

/** Metres to the right and up of a turned centre. */
internal fun offsetFrom(longitude: Double, latitude: Double, rotation: Double, to: DoubleArray): DoubleArray {
    val way = Geodesic.between(longitude, latitude, to[0], to[1])
    val direction = (way.bearing - rotation) * PI / 180
    return doubleArrayOf(way.distance * sin(direction), way.distance * cos(direction))
}

private fun fromCenter(longitude: Double, latitude: Double, rotation: Double, x: Double, y: Double): DoubleArray =
    destination(longitude, latitude, rotation + kotlin.math.atan2(x, y) * 180 / PI, hypot(x, y))

private fun destination(longitude: Double, latitude: Double, bearing: Double, distance: Double): DoubleArray =
    DoubleArray(2).also { Geodesic.destination(longitude, latitude, bearing, distance, it) }

private fun shortWay(degrees: Double): Double = degrees - 360.0 * kotlin.math.round(degrees / 360.0)
