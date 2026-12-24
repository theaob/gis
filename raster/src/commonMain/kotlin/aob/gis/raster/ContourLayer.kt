package aob.gis.raster

import aob.gis.geometry.Bounds
import aob.gis.map.LabelFont
import aob.gis.map.LineForm
import aob.gis.map.LocalPlane
import aob.gis.map.MapScene
import aob.gis.map.MapView
import aob.gis.map.Shape
import aob.gis.map.ShapeForm
import aob.gis.map.ShapeLayer
import aob.gis.map.ShapeStyle
import aob.gis.map.ShapeSymbol
import aob.gis.map.SymbolDrawing
import aob.gis.map.SymbolPath
import aob.gis.map.SymbolSketch
import aob.gis.map.SymbolText
import aob.gis.map.coversPlaces
import aob.gis.map.withRoom
import aob.gis.projection.Geodesic
import kotlin.concurrent.Volatile
import kotlin.coroutines.Continuation
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.coroutines.startCoroutine
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.log10
import kotlin.math.pow
import kotlin.math.round
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * Shows contour lines of a [DtedSource] on a map, for what is on the screen. Every fifth line is thicker and
 * has its height written on it.
 *
 * Add [shapes] to the map with [MapScene.addShapes], and call [update] before each frame. When the map stops
 * somewhere new, or at another zoom, the lines there are worked out: on the desktop on another thread, and in a
 * browser a little in each frame. What was there stays until they are ready.
 *
 * @param font for the heights on the lines. Without it there are none.
 * @param pixelScale the pixel ratio of the screen.
 */
public class ContourLayer(
    public val source: DtedSource,
    private val font: LabelFont? = null,
    private val pixelScale: Float = 1f,
) {
    /** The layer for the map. Its visibility, opacity and zoom range work as usual. A hidden layer loads nothing. */
    public val shapes: ShapeLayer = ShapeLayer(font).also { it.pixelScale = pixelScale }

    /**
     * Metres of height from one line to the next, or null to choose it by the zoom. If the lines would
     * lie too close together to tell them apart, some are left out. [shownInterval] tells what is drawn.
     */
    public var interval: Double? = null
        set(value) {
            require(value == null || value > 0) { "The interval must be above 0, but was $value" }
            field = value
        }

    /** The look of the lines. The width of every fifth line is 1.8 times as much. */
    public var style: ShapeStyle = ShapeStyle(lineRgb = 0xD9A66C, lineWidth = 1f, lineOpacity = 0.85f)
        set(value) {
            if (field == value) return
            field = value
            (adding?.loaded ?: shown)?.let(::startAdding)
        }

    /** The interval of the lines on the map, or null if there are none yet. */
    public val shownInterval: Double? get() = shown?.interval

    public var isLoading: Boolean = false
        private set

    /** What went wrong last, or an empty text. */
    public var problem: String = ""
        private set

    /** Where a piece of a line goes in [shapes]. Every fifth line is divided, and some of its pieces have a text. */
    private class Piece(val form: LineForm, val isThick: Boolean, val text: String)

    private class Loaded(val area: Bounds, val interval: Double, val spacing: Double, val pieces: List<Piece>)

    private var shown: Loaded? = null
    private val slices = Slices()

    /** Lines on their way to the map. The [old] ones go when all of the new ones are there. */
    private class Adding(val loaded: Loaded, val old: List<Int>) {
        var next = 0
    }

    private var adding: Adding? = null

    /** An answer from another thread. The next [update] takes it from here. */
    @Volatile
    private var arrived: Result<Loaded>? = null
    private var lastView = emptyList<Any?>()
    private var movedAt = 0
    private var isChecked = false

    /** Works out the lines that are missing on the screen. Call it before each frame, from the thread that draws. */
    public fun update(view: MapView, nowMillis: Int) {
        slices.goOn()
        arrived?.let { result ->
            arrived = null
            result.onSuccess {
                problem = ""
                startAdding(it)
            }.onFailure {
                isLoading = false
                problem = it.message ?: it::class.simpleName.orEmpty()
                // The file will not be any better in the next frame.
                isChecked = true
            }
        }
        addSome()
        val now = listOf(
            view.centerX, view.centerY, view.metresPerPixel, view.width, view.height, view.projection, view.globeBend, interval,
        )
        if (now != lastView) {
            // The first view needs no time to come to rest.
            movedAt = if (lastView.isEmpty()) nowMillis - SETTLE_MILLIS else nowMillis
            lastView = now
            isChecked = false
        }
        if (isLoading || isChecked || nowMillis - movedAt < SETTLE_MILLIS || !shapes.isShownAt(view.metresPerPixel)) return
        val area = view.visibleArea()
        val metres = groundMetresPerPixel(view) * pixelScale
        if (area.isEmpty || metres.isNaN()) return
        isChecked = true
        val wanted = intervalFor(metres, interval)
        val wide = area.withRoom(ROOM)
        val spacing = maxOf(
            STEP_PIXELS * metres / METRES_PER_DEGREE,
            // Between two heights of the file, the line is a gentle curve.
            source.finestSpacing / 2,
            sqrt(wide.width * wide.height / MOST_STEPS),
        )
        val before = shown
        if (before != null && before.interval == wanted && before.area.coversPlaces(area) &&
            before.spacing / spacing in 1 / MAX_CHANGE..MAX_CHANGE
        ) return
        isLoading = true
        val load: suspend () -> Loaded = {
            val pieces = ArrayList<Piece>()
            Labels(metres).addTo(pieces, source.contours(wide, wanted, spacing, slices), wanted)
            Loaded(wide, wanted, spacing, pieces)
        }
        load.startCoroutine(Continuation(EmptyCoroutineContext) { arrived = it })
    }

    private fun startAdding(loaded: Loaded) {
        isLoading = true
        // Lines that were only partly there make room for the new ones.
        val old = adding?.old
        if (old != null) shapes.ids.drop(old.size).forEach(shapes::remove)
        adding = Adding(loaded, shapes.ids)
    }

    /** Puts the next lines on the map. */
    private fun addSome() {
        val adding = adding ?: return
        val thin = style
        val thick = thin.copy(lineWidth = thin.lineWidth * 1.8f, lineOpacity = 1f)
        val pieces = adding.loaded.pieces
        var room = POINTS_IN_FRAME
        while (adding.next < pieces.size && room > 0) {
            val piece = pieces[adding.next++]
            val symbol = if (piece.text.isEmpty()) null else HeightOnLine(piece.text)
            shapes.add(Shape(piece.form, if (piece.isThick) thick else thin, symbol = symbol))
            room -= piece.form.points.size / 2
        }
        if (adding.next < pieces.size) return
        adding.old.forEach(shapes::remove)
        this.adding = null
        shown = adding.loaded
        isLoading = false
        isChecked = false
    }

    /** Divides every fifth line, so that heights can be written on it. */
    private inner class Labels(private val metresPerPixel: Double) {
        /** Longitude and latitude of the texts so far. */
        private val places = ArrayList<Double>()

        suspend fun addTo(pieces: ArrayList<Piece>, lines: List<ContourLine>, interval: Double) {
            for (line in lines) {
                slices.pause()
                val along = lengths(line.points)
                val length = along.last()
                // Spots in uneven land are no help.
                if (line.isClosed && length < SHORTEST_RING) continue
                val isThick = (line.height / interval).roundToInt() % 5 == 0
                if (!isThick || font == null || length < SHORTEST_NAMED) {
                    pieces += Piece(LineForm(line.points), isThick, "")
                    continue
                }
                val text = line.height.roundToInt().toString()
                var done = 0.0
                val count = maxOf((length / NAME_EVERY).roundToInt(), 1)
                for (part in 0 until count) {
                    val middle = straightest(line.points, along, length * part / count, length * (part + 1) / count) ?: continue
                    if (middle - REACH > done) pieces += Piece(LineForm(cut(line.points, along, done, middle - REACH)), true, "")
                    pieces += Piece(LineForm(cut(line.points, along, middle - REACH, middle + REACH)), true, text)
                    done = middle + REACH
                }
                if (done < length) pieces += Piece(LineForm(cut(line.points, along, done, length)), true, "")
            }
        }

        /** Pixels from the start of the line to each point. */
        private fun lengths(points: DoubleArray): DoubleArray {
            val result = DoubleArray(points.size / 2)
            for (i in 1 until result.size) {
                result[i] = result[i - 1] + distance(points[2 * i - 2], points[2 * i - 1], points[2 * i], points[2 * i + 1])
            }
            return result
        }

        private fun distance(fromX: Double, fromY: Double, toX: Double, toY: Double): Double =
            hypot((toX - fromX) * cos((fromY + toY) * PI / 360), toY - fromY) * METRES_PER_DEGREE / metresPerPixel

        /** The best place for a text in a part of the line, or null if there is none. */
        private fun straightest(points: DoubleArray, along: DoubleArray, from: Double, to: Double): Double? {
            var best = Double.NaN
            var most = LEAST_STRAIGHT
            val place = DoubleArray(6)
            var middle = from + REACH
            while (middle <= to - REACH) {
                pointAt(points, along, middle - REACH, place, 0)
                pointAt(points, along, middle + REACH, place, 2)
                val straight = distance(place[0], place[1], place[2], place[3]) / (2 * REACH)
                if (straight > most) {
                    pointAt(points, along, middle, place, 4)
                    if (isFree(place[4], place[5])) {
                        most = straight
                        best = middle
                    }
                }
                middle += REACH / 2
            }
            if (best.isNaN()) return null
            pointAt(points, along, best, place, 4)
            places += place[4]
            places += place[5]
            return best
        }

        private fun isFree(longitude: Double, latitude: Double): Boolean {
            for (i in places.indices step 2) if (distance(places[i], places[i + 1], longitude, latitude) < NAME_ROOM) return false
            return true
        }

        /** The first point at or after a place on the line, and at least 1. */
        private fun indexAt(along: DoubleArray, place: Double): Int {
            var low = 1
            var high = along.size - 1
            while (low < high) {
                val middle = (low + high) / 2
                if (along[middle] < place) low = middle + 1 else high = middle
            }
            return low
        }

        private fun pointAt(points: DoubleArray, along: DoubleArray, place: Double, target: DoubleArray, at: Int) {
            val next = indexAt(along, place)
            val step = along[next] - along[next - 1]
            val share = if (step > 0) ((place - along[next - 1]) / step).coerceIn(0.0, 1.0) else 0.0
            for (axis in 0..1) {
                val before = points[2 * next - 2 + axis]
                target[at + axis] = before + (points[2 * next + axis] - before) * share
            }
        }

        private fun cut(points: DoubleArray, along: DoubleArray, from: Double, to: Double): DoubleArray {
            var first = indexAt(along, from)
            while (first < along.size && along[first] <= from) first++
            var last = first
            while (last < along.size && along[last] < to) last++
            val result = DoubleArray((last - first + 2) * 2)
            pointAt(points, along, from, result, 0)
            points.copyInto(result, 2, 2 * first, 2 * last)
            pointAt(points, along, to, result, result.size - 2)
            return result
        }
    }

    /** A piece of a line with a gap in the middle, and the height in the gap. */
    private data class HeightOnLine(val text: String) : ShapeSymbol {
        override val sketch: SymbolSketch get() = SymbolSketch.LINE

        override fun draw(form: ShapeForm, style: ShapeStyle, plane: LocalPlane, clip: Bounds?, pixelScale: Float): SymbolDrawing {
            val points = plane.toPixels(form.rings()[0])
            val count = points.size / 2
            val middleX = (points[0] + points[2 * count - 2]) / 2
            val middleY = (points[1] + points[2 * count - 1]) / 2
            // The line runs almost straight here, so the way along its chord tells where the gap is.
            val chord = hypot(points[2 * count - 2] - points[0], points[2 * count - 1] - points[1]).coerceAtLeast(1e-9)
            val alongX = (points[2 * count - 2] - points[0]) / chord
            val alongY = (points[2 * count - 1] - points[1]) / chord
            fun along(i: Int) = (points[2 * i] - middleX) * alongX + (points[2 * i + 1] - middleY) * alongY
            val half = text.length * DIGIT_WIDTH / 2 + 3
            var before = 0
            while (before + 1 < count && along(before + 1) < -half) before++
            var after = count - 1
            while (after > before + 1 && along(after - 1) > half) after--

            /** The place where the line reaches the gap, between two points. */
            fun edge(from: Int, to: Int, target: Double): DoubleArray {
                val start = along(from)
                val step = along(to) - start
                val share = if (step == 0.0) 0.0 else ((target - start) / step).coerceIn(0.0, 1.0)
                return DoubleArray(2) { points[2 * from + it] + (points[2 * to + it] - points[2 * from + it]) * share }
            }
            val left = edge(before, minOf(before + 1, count - 1), -half)
            val right = edge(after, maxOf(after - 1, 0), half)
            return SymbolDrawing(
                listOf(
                    SymbolPath(points.copyOf(2 * before + 2) + left, false, style),
                    SymbolPath(right + points.copyOfRange(2 * after, points.size), false, style),
                ),
                listOf(
                    SymbolText(
                        text, (left[0] + right[0]) / 2, (left[1] + right[1]) / 2,
                        angle = atan2(right[1] - left[1], right[0] - left[0]) * 180 / PI, rgb = style.textRgb,
                    ),
                ),
            )
        }
    }

    internal companion object {
        private const val SETTLE_MILLIS = 150
        private const val METRES_PER_DEGREE = 111_195.0

        /** Part of the screen beyond each of its edges for which there are lines too. */
        private const val ROOM = 0.25

        /** Pixels between two heights that the lines are made from. */
        private const val STEP_PIXELS = 3.0
        /** Drawing thousands of new lines at once would hold up a frame. */
        private const val POINTS_IN_FRAME = 5_000
        private const val MOST_STEPS = 1_000_000.0

        /** After a larger change of the zoom, the lines are made again. */
        private const val MAX_CHANGE = 1.6

        // Lengths in pixels.
        private const val SHORTEST_RING = 12.0
        private const val SHORTEST_NAMED = 140.0
        private const val NAME_EVERY = 500.0
        private const val NAME_ROOM = 90.0

        /** Half the length of the piece with a text. */
        private const val REACH = 32.0
        private const val DIGIT_WIDTH = 7.0

        /** Distance between the ends of a piece with a text, as a part of its length. */
        private const val LEAST_STRAIGHT = 0.9

        /** Metres on the ground for each pixel in the middle of the screen, or NaN if there is no ground. */
        fun groundMetresPerPixel(view: MapView): Double {
            val middle = view.toGeographic(view.width / 2.0, view.height / 2.0)
            val below = view.toGeographic(view.width / 2.0, view.height / 2.0 + 10)
            if (middle.any { it.isNaN() } || below.any { it.isNaN() }) return Double.NaN
            return Geodesic.between(middle[0], middle[1], below[0], below[1]).distance / 10
        }

        /** The interval to draw: 1, 2 or 5 times 10 or 100, at most 1000, or a multiple of [wanted]. */
        fun intervalFor(metresPerPixel: Double, wanted: Double?): Double {
            // On a slope of 22 degrees, lines are 6 to 15 pixels apart with these.
            if (wanted == null) return niceAbove(2.5 * metresPerPixel).coerceIn(10.0, 1000.0)
            // Closer than this, even gentle slopes would be one dark spot.
            return wanted * niceAbove(metresPerPixel / wanted).coerceAtLeast(1.0)
        }

        private fun niceAbove(number: Double): Double {
            val unit = 10.0.pow(floor(log10(number)))
            val nice = listOf(1, 2, 5, 10).first { it * unit >= number * (1 - 1e-9) } * unit
            // Below 1, a power of ten is not exact, and nobody needs it.
            return if (nice >= 1) round(nice) else nice
        }
    }
}
