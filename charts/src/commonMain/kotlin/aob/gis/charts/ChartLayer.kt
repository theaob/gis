package aob.gis.charts

import aob.gis.geometry.Bounds
import aob.gis.map.LabelFont
import aob.gis.map.LineDash
import aob.gis.map.LineForm
import aob.gis.map.MapScene
import aob.gis.map.MapView
import aob.gis.map.Mark
import aob.gis.map.Shape
import aob.gis.map.ShapeLayer
import aob.gis.map.ShapeStyle
import aob.gis.map.TextMark
import aob.gis.map.coversPlaces
import aob.gis.map.withRoom
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.TimeSource

/** Something on a chart that a click hits. [depth] is that of the sounding, in metres, or null for all other things. */
public class ChartHit(public val feature: ChartFeature, public val cell: ChartCell, public val depth: Double? = null)

/**
 * Shows nautical charts on a map. More detailed charts lie above the others, and each is shown when the map is close enough
 * for it. From further away, a dashed frame tells where it is.
 *
 * Add [shapes] to the map with [MapScene.addShapes], and call [update] before each frame. The work is divided over many
 * frames, so the map goes on moving, and what was there before stays until the new picture is ready.
 *
 * It is made for an overview, and not for navigation: it doesn't replace an approved system.
 *
 * @param font for soundings, names and lights. Without it there are only symbols.
 * @param pixelScale the pixel ratio of the screen.
 */
public class ChartLayer(font: LabelFont? = null, private val pixelScale: Float = 1f) {
    /** The layer for the map. Its visibility, opacity and zoom range work as usual. A hidden layer does no work. */
    public val shapes: ShapeLayer = ShapeLayer(font).also { it.pixelScale = pixelScale }

    /** The charts, in any order. Two with the same name would lie above each other. */
    public var cells: List<ChartCell> = emptyList()
        set(value) {
            field = value.toList()
            val kept = field.toSet()
            drawn.keys.retainAll(kept)
            frames.keys.retainAll(kept)
            isStale = true
        }

    public var settings: ChartSettings = ChartSettings()
        set(value) {
            if (field == value) return
            field = value
            isStale = true
        }

    /** True while a new picture is being made. */
    public val isWorking: Boolean get() = work != null

    /** Charts that are shown with more than their frame. */
    public var shownCells: List<ChartCell> = emptyList()
        private set

    private val drawn = HashMap<ChartCell, DrawnCell>()
    private val frames = HashMap<ChartCell, DrawnShape>()
    private var work: Iterator<Unit>? = null
    private var isStale = false

    /** A shape on the map, with its number there. The [round] in which it was last wanted tells if it can go. */
    private class Placed(val shape: DrawnShape, val id: Int, var round: Int)

    /** All shapes on the map from bottom to top, also while they change. */
    private val placed = ArrayList<Placed>()
    private var round = 0
    private var lastId = 0
    private var shownArea = Bounds.EMPTY
    private var shownScale = 0.0

    private var lastView = emptyList<Any>()
    private var movedAt = 0
    private var workedAt = 0

    /** Points of new shapes in this frame. The map divides them into triangles when it draws. */
    private var pointsInFrame = 0

    /** Goes on with the work. Call it before each frame, from the thread that draws. */
    public fun update(view: MapView, nowMillis: Int) {
        val now = listOf(view.centerX, view.centerY, view.metresPerPixel, view.width, view.height, view.projection.name, view.globeBend)
        if (now != lastView) {
            movedAt = if (lastView.isEmpty()) nowMillis - SETTLE_MILLIS else nowMillis
            lastView = now
        }
        if (!shapes.isShownAt(view.metresPerPixel)) return
        if (isStale || work == null && nowMillis - movedAt >= SETTLE_MILLIS) {
            val area = view.visibleArea()
            val scale = scaleOf(view)
            val fits = !isStale && shownArea.coversPlaces(area) && scale / shownScale in 1 / MAX_CHANGE..MAX_CHANGE
            if (!area.isEmpty && scale > 0 && !fits) {
                isStale = false
                shownArea = area.withRoom(ROOM)
                shownScale = scale
                work = build(shownArea, scale).iterator()
            }
        }
        val work = work ?: return
        val started = TimeSource.Monotonic.markNow()
        // On a computer that draws slowly, the work would never end with a few milliseconds in each frame.
        val time = ((nowMillis - workedAt) / 4).coerceIn(FRAME_MILLIS, 20 * FRAME_MILLIS)
        workedAt = nowMillis
        pointsInFrame = 0
        while (work.hasNext()) {
            work.next()
            if (pointsInFrame > POINTS_IN_FRAME * time / FRAME_MILLIS || started.elapsedNow() > time.milliseconds) return
        }
        this.work = null
    }

    /** The scale of the map is 1 to this, on a screen with pixels of the usual size. */
    private fun scaleOf(view: MapView): Double {
        val middle = view.middle()
        val above = view.toPixel(middle[0], middle[1])
        val step = view.metresPerPixel * 50 / METRES_PER_DEGREE
        val below = view.toPixel(middle[0], middle[1] - minOf(step, 1.0) * if (middle[1] < -80) -1 else 1)
        val pixels = hypot(below[0] - above[0], below[1] - above[1])
        if (!(pixels > 0)) return 0.0
        return minOf(step, 1.0) * METRES_PER_DEGREE / pixels * pixelScale / PIXEL_METRES
    }

    /** Yields after each small piece of work. */
    private fun build(area: Bounds, scale: Double): Sequence<Unit> = sequence {
        val settings = settings
        val near = cells.filter { meets(it.bounds, area) }.sortedByDescending { it.scale }
        // A chart without a scale is taken for one of a coast.
        fun scaleOf(cell: ChartCell) = if (cell.scale > 0) cell.scale.toDouble() else 100_000.0
        val detailed = near.filter { scale <= scaleOf(it) * DETAIL_UP_TO }
        val ground = near.filter { scale <= scaleOf(it) * GROUND_UP_TO }
        for (cell in ground) {
            if (drawn[cell]?.settings == settings) continue
            val portrayal = Portrayal(cell, settings)
            yieldAll(portrayal.steps())
            drawn[cell] = portrayal.result()
        }

        val wanted = ArrayList<DrawnShape>()
        for (cell in near) if (cell !in ground) wanted += frameOf(cell)
        for (cell in ground) {
            val isDetailed = cell in detailed
            for (shape in drawn.getValue(cell).shapes) {
                if (!isDetailed && shape.order > Portrayal.GROUND) break
                if (scale <= shape.smallestScale && meets(shape.bounds, area)) wanted += shape
            }
            yield(Unit)
        }
        val marks = chooseMarks(near, ground, detailed, area, scale)
        place(wanted)
        shapes.marks = marks
        shownCells = ground
    }

    /**
     * Puts shapes on the map, and keeps those that are there already. New ones start under the old ones that are no longer
     * wanted. Those go at the end, so the picture never has holes.
     */
    private suspend fun SequenceScope<Unit>.place(wanted: List<DrawnShape>) {
        round++
        val there = placed.mapTo(HashSet()) { it.shape }
        var at = 0
        for (shape in wanted) {
            var found = if (shape in there) at else placed.size
            while (found < placed.size && placed[found].shape !== shape) found++
            if (found < placed.size) {
                placed[found].round = round
                at = found + 1
                continue
            }
            placed.add(at, Placed(shape, ++lastId, round))
            shapes.insert(lastId, shape.shape, at++)
            pointsInFrame += 4 + shape.shape.form.rings().sumOf { it.size } / 2
            yield(Unit)
        }
        shapes.removeAll(placed.filter { it.round != round }.map { it.id })
        placed.removeAll { it.round != round }
    }

    private fun frameOf(cell: ChartCell): DrawnShape {
        val rgb = ChartColors.of(settings.palette).magenta
        frames[cell]?.takeIf { it.shape.style.lineRgb == rgb }?.let { return it }
        val line = with(cell.bounds) { LineForm(doubleArrayOf(minX, minY, maxX, minY, maxX, maxY, minX, maxY, minX, minY)) }
        val shape = Shape(line, ShapeStyle(rgb, lineWidth = 1.2f, dash = LineDash.DASHED))
        return DrawnShape(shape, cell.bounds, 0, Portrayal.ANY_SCALE).also { frames[cell] = it }
    }

    /** Symbols, soundings and texts for a scale, without those that would cover each other. */
    private suspend fun SequenceScope<Unit>.chooseMarks(
        near: List<ChartCell>, ground: List<ChartCell>, detailed: List<ChartCell>, area: Bounds, scale: Double,
    ): List<Mark> {
        val result = ArrayList<Mark>()
        // Pixels on the screen, for distances only, so any projection will do.
        val perDegree = METRES_PER_DEGREE / (scale * PIXEL_METRES)
        val across = perDegree * cos((area.minY + area.maxY) / 2 * PI / 180)
        val room = OccupiedBoxes()
        for (cell in near) {
            if (cell in ground) continue
            val x = (cell.bounds.minX + cell.bounds.maxX) / 2
            val y = (cell.bounds.minY + cell.bounds.maxY) / 2
            if (cell.bounds.isEmpty || !area.hasPlace(x, y) || cell.bounds.width * across < cell.name.length * LETTER_WIDTH) continue
            result += TextMark(x, y, cell.name, ChartColors.of(settings.palette).magenta)
        }
        val texts = ArrayList<Pair<DrawnMark, ChartCell>>()
        val symbols = ArrayList<DrawnMark>()
        val crowd = OccupiedBoxes()
        val places = HashSet<Pair<Double, Double>>()
        fun above(cell: ChartCell) = detailed.filter { it.scale < cell.scale && meets(it.bounds, cell.bounds) }
        for (cell in detailed) {
            val above = above(cell)
            val drawn = drawn.getValue(cell)
            for (mark in drawn.marks) {
                if (scale > mark.smallestScale || !area.hasPlace(mark.longitude, mark.latitude) ||
                    above.any { it.covers(mark.longitude, mark.latitude) }
                ) continue
                if (mark.kind == MarkKind.TEXT) {
                    texts += mark to cell
                    continue
                }
                // A symbol that is larger than its area says more than there is.
                if (mark.room > 0 && mark.room * perDegree < SMALLEST_AREA) continue
                symbols += mark
            }
            yield(Unit)
        }
        val shown = ArrayList<DrawnMark>()
        for (mark in symbols.sortedBy { it.rank }) {
            // Where symbols crowd, only the first is shown. Those of one place, such as a buoy and its light, belong together.
            val place = mark.longitude to mark.latitude
            if (place !in places) {
                if (!crowd.take(mark.longitude * across, mark.latitude * perDegree, SYMBOL_ROOM, SYMBOL_ROOM, isFirm = false)) continue
                places += place
            }
            shown += mark
            room.take(mark.longitude * across, mark.latitude * perDegree, SYMBOL_SIZE, SYMBOL_SIZE)
        }
        yield(Unit)
        // The most important ones above the others.
        val above = shown.sortedByDescending { it.rank }.flatMapTo(ArrayList()) { it.marks }
        for ((mark, _) in texts.sortedBy { it.first.rank }) {
            val text = mark.marks.first() as TextMark
            val width = (text.text.length + text.lowered.length) * LETTER_WIDTH
            if (mark.room > 0 && mark.room * perDegree < width) continue
            val x = mark.longitude * across + text.offsetX + width * (0.5 - text.align)
            val y = mark.latitude * perDegree - text.offsetY
            if (room.take(x, y, width, LINE_HEIGHT, isFirm = false)) above += mark.marks
        }
        for (cell in detailed) {
            result += chooseSoundings(drawn.getValue(cell), above(cell), room, area, scale, across, perDegree)
            yield(Unit)
        }
        return result + above
    }

    /**
     * Of soundings that are too close together, the least depth is shown. Those that are deep enough for the ship also make
     * room for the symbols and texts in [taken].
     */
    private fun chooseSoundings(
        cell: DrawnCell, above: List<ChartCell>, taken: OccupiedBoxes, area: Bounds, scale: Double, across: Double, perDegree: Double,
    ): List<Mark> {
        class Sounding(val x: Double, val y: Double, val depth: Double)

        val found = ArrayList<Sounding>()
        for (soundings in cell.soundings) {
            if (scale > soundings.smallestScale || !meets(soundings.feature.bounds, area)) continue
            val points = soundings.feature.points
            for (i in soundings.feature.depths.indices) {
                val x = points[2 * i]
                val y = points[2 * i + 1]
                if (area.hasPlace(x, y) && above.none { it.covers(x, y) }) found += Sounding(x, y, soundings.feature.depths[i])
            }
        }
        found.sortBy { it.depth }
        val places = OccupiedBoxes()
        val portrayal = Portrayal(cell.cell, cell.settings)
        return found.filter { places.take(it.x * across, it.y * perDegree, SOUNDING_WIDTH, SOUNDING_HEIGHT, isFirm = false) }
            .filter { it.depth <= cell.settings.safetyDepth || taken.take(it.x * across, it.y * perDegree, NUMBER_WIDTH, NUMBER_HEIGHT, isFirm = false) }
            .flatMap { portrayal.sounding(it.x, it.y, it.depth) }
    }

    /**
     * What the charts have within [radius] pixels of a pixel, from the most detailed chart there: points first, then lines,
     * and then areas from small to large.
     */
    public fun featuresAt(scene: MapScene, pixelX: Float, pixelY: Float, radius: Float): List<ChartHit> {
        val view = scene.view
        if (!shapes.isShownAt(view.metresPerPixel)) return emptyList()
        val (longitude, latitude) = view.toGeographic(pixelX.toDouble(), pixelY.toDouble())
        if (longitude.isNaN() || latitude.isNaN()) return emptyList()
        val x = longitude - 360 * floor((longitude + 180) / 360)
        val cell = shownCells.lastOrNull { it.covers(x, latitude) } ?: return emptyList()
        val perDegree = METRES_PER_DEGREE / (scaleOf(view) * PIXEL_METRES / pixelScale)
        val across = perDegree * cos(latitude * PI / 180)
        val reach = radius / minOf(across, perDegree)
        val hits = ArrayList<Pair<Double, ChartHit>>()
        for (feature in cell.features) {
            val bounds = feature.bounds
            if (feature.type.startsWith("M_") || x < bounds.minX - reach || x > bounds.maxX + reach || latitude < bounds.minY - reach || latitude > bounds.maxY + reach) continue
            when (feature.geometry) {
                ChartGeometry.POINT, ChartGeometry.SOUNDINGS -> {
                    val points = feature.points
                    val nearest = (0 until points.size / 2).minByOrNull { hypot((points[2 * it] - x) * across, (points[2 * it + 1] - latitude) * perDegree) } ?: continue
                    val distance = hypot((points[2 * nearest] - x) * across, (points[2 * nearest + 1] - latitude) * perDegree)
                    if (distance <= radius) hits += distance to ChartHit(feature, cell, feature.depths.getOrNull(nearest))
                }
                ChartGeometry.LINE -> {
                    val distance = feature.lines.minOfOrNull { distance(it, x, latitude, across, perDegree) } ?: continue
                    if (distance <= radius) hits += LINES + distance to ChartHit(feature, cell)
                }
                ChartGeometry.AREA -> if (feature.contains(x, latitude)) hits += AREAS + bounds.width * bounds.height to ChartHit(feature, cell)
                ChartGeometry.NONE -> Unit
            }
        }
        return hits.sortedBy { it.first }.map { it.second }
    }

    private fun distance(line: DoubleArray, x: Double, y: Double, across: Double, up: Double): Double {
        var least = Double.MAX_VALUE
        for (i in 0 until line.size - 2 step 2) {
            val fromX = (line[i] - x) * across
            val fromY = (line[i + 1] - y) * up
            val stepX = (line[i + 2] - line[i]) * across
            val stepY = (line[i + 3] - line[i + 1]) * up
            val square = stepX * stepX + stepY * stepY
            val part = if (square == 0.0) 0.0 else (-(fromX * stepX + fromY * stepY) / square).coerceIn(0.0, 1.0)
            least = minOf(least, hypot(fromX + part * stepX, fromY + part * stepY))
        }
        return least
    }

    /** Boxes on the screen that must not cover each other. */
    private class OccupiedBoxes {
        private val squares = HashMap<Long, ArrayList<DoubleArray>>()

        /**
         * Takes the box around a point, unless something is there already.
         *
         * @param isFirm takes it in any case.
         */
        fun take(x: Double, y: Double, width: Double, height: Double, isFirm: Boolean = true): Boolean {
            val columns = floor((x - width / 2) / SQUARE).toLong()..floor((x + width / 2) / SQUARE).toLong()
            val rows = floor((y - height / 2) / SQUARE).toLong()..floor((y + height / 2) / SQUARE).toLong()
            if (!isFirm) for (column in columns) for (row in rows) {
                val taken = squares[column * ROW + row] ?: continue
                if (taken.any { abs(it[0] - x) < (it[2] + width) / 2 && abs(it[1] - y) < (it[3] + height) / 2 }) return false
            }
            val box = doubleArrayOf(x, y, width, height)
            for (column in columns) for (row in rows) squares.getOrPut(column * ROW + row) { ArrayList(4) } += box
            return true
        }

        private companion object {
            const val SQUARE = 48.0
            const val ROW = 4_000_000_000L
        }
    }

    internal companion object {
        private const val SETTLE_MILLIS = 150
        private const val METRES_PER_DEGREE = 111_195.0

        /** The size of a pixel that web maps count with. */
        private const val PIXEL_METRES = 0.00028

        /** Part of the screen beyond each of its edges that is drawn too. */
        private const val ROOM = 0.4

        /** After a larger change of the zoom, the marks are chosen again. */
        private const val MAX_CHANGE = 1.15

        /** How much smaller than its own scale a chart is shown with everything, and with only water and land. */
        private const val DETAIL_UP_TO = 4.0
        private const val GROUND_UP_TO = 40.0

        private const val FRAME_MILLIS = 5
        private const val POINTS_IN_FRAME = 6_000

        // Sizes in pixels.
        private const val LETTER_WIDTH = 6.5
        private const val LINE_HEIGHT = 14.0
        private const val SYMBOL_SIZE = 14.0
        private const val SYMBOL_ROOM = 14.0
        private const val SMALLEST_AREA = 24.0
        private const val SOUNDING_WIDTH = 30.0
        private const val SOUNDING_HEIGHT = 22.0
        private const val NUMBER_WIDTH = 18.0
        private const val NUMBER_HEIGHT = 12.0

        /** Puts lines after points, and areas after lines. */
        private const val LINES = 1e3
        private const val AREAS = 1e6

        private fun Bounds.hasPlace(longitude: Double, latitude: Double) =
            latitude in minY..maxY && (longitude in minX..maxX || longitude + 360 in minX..maxX)

        /** The area can reach past longitude 180. */
        fun meets(bounds: Bounds, area: Bounds): Boolean = !bounds.isEmpty && bounds.minY <= area.maxY && bounds.maxY >= area.minY &&
            (bounds.minX <= area.maxX && bounds.maxX >= area.minX || bounds.minX + 360 <= area.maxX && bounds.maxX + 360 >= area.minX)
    }
}
