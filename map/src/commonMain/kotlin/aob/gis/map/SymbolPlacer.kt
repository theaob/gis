package aob.gis.map

import aob.gis.geometry.Bounds
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.round
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tan
import kotlin.time.TimeSource

/** A text or picture of a symbol, and where on the screen it is after [locate]. */
internal class PlacedText(val text: SymbolText, x: Int, y: Int, rightX: Int, rightY: Int) : Placed(x, y, rightX, rightY)

internal class PlacedPicture(val image: SymbolPicture, x: Int, y: Int, rightX: Int, rightY: Int) : Placed(x, y, rightX, rightY)

/** Two places on the grid: the one that something belongs to, and one to the right of it on its plane. */
internal sealed class Placed(
    private val unitsX: Int, private val unitsY: Int, private val besideX: Int, private val besideY: Int,
) {
    var x = 0f
        private set
    var y = 0f
        private set

    /** Where the right of the plane is on the screen, right and down. Its length is 1. */
    var rightX = 1f
        private set
    var rightY = 0f
        private set

    /** The direction in which the text runs. */
    var alongX = 1f
        private set
    var alongY = 0f
        private set

    /** Returns false if it is on the far side of the globe. */
    fun locate(place: ScreenPlacement, angle: Double, isUpright: Boolean): Boolean {
        if (!place.locatePoint(unitsX, unitsY)) return false
        x = place.x
        y = place.y
        rightX = 1f
        rightY = 0f
        if (!isUpright && place.locatePoint(besideX, besideY)) {
            val length = hypot(place.x - x, place.y - y)
            // The place beside it can be on the other copy of a world that repeats.
            if (length > 0f && length < MAX_STEP) {
                rightX = (place.x - x) / length
                rightY = (place.y - y) / length
            }
        }
        val cos = cos(angle * PI / 180).toFloat()
        val sin = sin(angle * PI / 180).toFloat()
        alongX = rightX * cos - rightY * sin
        alongY = rightX * sin + rightY * cos
        // Nobody sees such a small turn, but the letters would no longer be sharp.
        if (abs(alongY) < 0.01f) {
            alongX = if (alongX < 0) -1f else 1f
            alongY = 0f
        }
        return true
    }

    fun turnRound() {
        alongX = -alongX
        alongY = -alongY
    }

    private companion object {
        const val MAX_STEP = 2000f
    }
}

/** The drawing of a symbol on the map, and what it was made for. */
internal class PlacedSymbol(
    /** Metres of the projection for each metre on the ground, at the middle of the symbol. */
    val stretch: Double,
    val plane: LocalPlane,
    /** The largest side of the form on the plane. */
    val extent: Double,
    /** The part that was drawn, or null for all of it. */
    val clip: Bounds?,
    val texts: List<PlacedText>,
    val pictures: List<PlacedPicture>,
) {
    /** Set if the symbol is only a few pixels large, or [draw][ShapeSymbol.draw] gave nothing. */
    var isPlain = false

    /** Set if there was no time to draw it. Its outline is there in the meantime. */
    var isWaiting = false
}

/** Draws the symbols of a [ShapeLayer], and finds out when they have to be drawn again. */
internal class SymbolPlacer(private val scene: MapScene) {
    private val view = scene.view
    private var place: ScreenPlacement? = null

    // The view and the scale at the last frame, to see when the map stands still.
    private val seen = DoubleArray(7) { Double.NaN }
    private var checkedAll = false
    private var pixelScale = 1f

    /** True if the zoom has changed since the last frame. */
    var isMoving = false
        private set

    /** Average time to draw a symbol. */
    private var averageMillis = 0.5

    /** Time spent since the start of the frame. */
    private var spentMillis = 0.0

    /** True if symbols were left as outlines since the start of the frame. */
    var hasWaiting = false
        private set

    /** Returns false if nothing has changed since every symbol was checked. */
    fun startFrame(pixelScale: Float): Boolean {
        this.pixelScale = pixelScale
        spentMillis = 0.0
        hasWaiting = false
        val now = doubleArrayOf(
            view.metresPerPixel, view.centerX, view.centerY, view.width.toDouble(), view.height.toDouble(), view.globeBend,
            pixelScale.toDouble(),
        )
        isMoving = now[0] != seen[0] && !seen[0].isNaN()
        val isSame = now.contentEquals(seen)
        now.copyInto(seen)
        if (isSame && checkedAll) return false
        // After the last step of a zoom, one more frame draws everything for the new scale.
        checkedAll = !isMoving
        place = ScreenPlacement(scene, 0)
        return true
    }

    fun checkAgain() {
        checkedAll = false
    }

    /** How many symbols a frame can redraw. Those that an app changes come on top of this. */
    fun roomInFrame(): Int = (FRAME_MILLIS / averageMillis).toInt().coerceIn(1, 500)

    fun isInSight(symbol: PlacedSymbol, isNear: (ScreenPlacement) -> Boolean): Boolean {
        val place = checkNotNull(place)
        if (place.globe == null) return isNear(place)
        if (symbol.extent * symbol.plane.metresPerPixel > LARGE) return true
        val pixel = view.toPixel(symbol.plane.longitude, symbol.plane.latitude)
        return !pixel[0].isNaN()
    }

    fun isOld(symbol: PlacedSymbol): Boolean {
        if (symbol.isWaiting) return true
        val scale = scaleOf(symbol.stretch)
        val change = scale / symbol.plane.metresPerPixel
        if (change > MAX_CHANGE || change < 1 / MAX_CHANGE) return true
        if (!isMoving && abs(change - 1) > 1e-3 && !(symbol.isPlain && symbol.extent / change < TINY)) return true
        if (symbol.clip == null) return false
        val seen = visiblePart(symbol.plane) ?: return true
        return seen.minX < symbol.clip.minX || seen.maxX > symbol.clip.maxX ||
            seen.minY < symbol.clip.minY || seen.maxY > symbol.clip.maxY
    }

    /** Metres on the ground for each pixel of a plane. */
    private fun scaleOf(stretch: Double) = view.metresPerPixel / stretch * pixelScale

    /** Appends the records of a shape with a symbol. */
    fun draw(shape: Shape, tessellator: ShapeTessellator, pixelScale: Float): PlacedSymbol {
        this.pixelScale = pixelScale
        val started = TimeSource.Monotonic.markNow()
        val rings = shape.form.rings()
        val middle = middleOf(rings[0])
        val stretch = if (view.isGlobe) 1.0 else MapView.scaleFactor(view.projection, middle[0], middle[1])
            .takeIf { it.isFinite() && it > 0 } ?: 1.0
        val plane = LocalPlane(middle[0], middle[1], scaleOf(stretch))
        val outline = plane.toPixels(rings[0])
        val box = boxOf(outline)
        val extent = maxOf(box.width, box.height)
        val isTiny = extent < TINY
        val clip = if (extent > CLIP_SCREENS * maxOf(view.width, view.height) / pixelScale) visiblePart(plane)?.let(::widened) else null
        val isWaiting = !isTiny && spentMillis > MOST_MILLIS
        val drawing = if (isTiny || isWaiting) null else shape.symbol?.draw(shape.form, shape.style, plane, clip, pixelScale)
        if (drawing == null) {
            tessellator.add(shape)
            return PlacedSymbol(stretch, plane, extent, null, emptyList(), emptyList()).also {
                it.isPlain = true
                it.isWaiting = isWaiting
                if (isWaiting) {
                    hasWaiting = true
                    checkAgain()
                }
            }
        }
        for (path in drawing.paths) add(path, plane, tessellator)
        val texts = drawing.texts.takeIf { extent >= NAMED }.orEmpty().mapNotNull { text ->
            placeAt(plane, text.x, text.y)?.let { PlacedText(text, it[0], it[1], it[2], it[3]) }
        }
        val pictures = drawing.pictures.mapNotNull { picture ->
            placeAt(plane, picture.x, picture.y)?.let { PlacedPicture(picture, it[0], it[1], it[2], it[3]) }
        }
        spentMillis += started.elapsedNow().inWholeMicroseconds / 1000.0
        // Slow ones are mostly the first of their kind, which load something.
        val millis = (started.elapsedNow().inWholeMicroseconds / 1000.0).coerceIn(0.01, 5.0)
        averageMillis += (millis - averageMillis) * 0.05
        return PlacedSymbol(stretch, plane, extent, clip, texts, pictures)
    }

    private fun add(path: SymbolPath, plane: LocalPlane, tessellator: ShapeTessellator) {
        val pixels = withShortEdges(path.points, plane, path.isClosed)
        if (pixels.size < 4) return
        val places = plane.toPlaces(pixels)
        val form = if (path.isClosed && places.size >= 6) PolygonForm(listOf(places)) else LineForm(places)
        tessellator.add(Shape(form, path.style))
    }

    /**
     * A straight line on the plane bends on the map. Between points this close, nobody can see it.
     * Points that repeat are left out.
     */
    private fun withShortEdges(points: DoubleArray, plane: LocalPlane, isClosed: Boolean): DoubleArray {
        val bend = tan(minOf(abs(plane.latitude), 84.0) * PI / 180).coerceAtLeast(1.0)
        val longest = sqrt(2.0 * GlobeCamera.EARTH_RADIUS / plane.metresPerPixel / bend).coerceAtLeast(4.0)
        val result = ArrayList<Double>(points.size + 8)
        fun addPoint(x: Double, y: Double) {
            if (!x.isFinite() || !y.isFinite()) return
            if (result.isNotEmpty() && result[result.size - 2] == x && result[result.size - 1] == y) return
            result += x
            result += y
        }
        val count = points.size / 2
        for (i in 0 until count) {
            val x = points[2 * i]
            val y = points[2 * i + 1]
            addPoint(x, y)
            val next = if (i + 1 < count) i + 1 else if (isClosed) 0 else break
            val stepX = points[2 * next] - x
            val stepY = points[2 * next + 1] - y
            val length = hypot(stepX, stepY)
            if (!(length > longest)) continue
            val steps = (length / longest).toInt().coerceAtMost(MAX_STEPS) + 1
            for (step in 1 until steps) addPoint(x + stepX * step / steps, y + stepY * step / steps)
        }
        return result.toDoubleArray()
    }

    /** The place on the grid and one to the right of it, or null if the projection cannot show it. */
    private fun placeAt(plane: LocalPlane, x: Double, y: Double): IntArray? {
        val points = plane.toPlaces(doubleArrayOf(x, y, x + 20, y))
        view.projection.forward(points, 0, points, 0, 2)
        if (points.any { it.isNaN() }) return null
        val grid = scene.grid
        return IntArray(4) {
            if (it % 2 == 0) WorldGrid.wrap(grid.toUnitsX(points[it])) else round(grid.toUnitsY(points[it])).toInt()
        }
    }

    /** The part of a plane that is on the screen, or null if the screen shows more than the earth. */
    private fun visiblePart(plane: LocalPlane): Bounds? {
        val places = DoubleArray(18)
        for (i in 0..8) {
            val place = view.toGeographic(view.width * (i % 3) / 2.0, view.height * (i / 3) / 2.0)
            if (place[0].isNaN() || place[1].isNaN()) return null
            place.copyInto(places, 2 * i)
        }
        return boxOf(plane.toPixels(places))
    }

    private fun widened(part: Bounds) = Bounds(
        part.minX - part.width / 2, part.minY - part.height / 2, part.maxX + part.width / 2, part.maxY + part.height / 2,
    )

    private fun boxOf(points: DoubleArray): Bounds {
        var minX = points[0]
        var minY = points[1]
        var maxX = minX
        var maxY = minY
        for (i in 2 until points.size step 2) {
            minX = minOf(minX, points[i])
            maxX = maxOf(maxX, points[i])
            minY = minOf(minY, points[i + 1])
            maxY = maxOf(maxY, points[i + 1])
        }
        return Bounds(minX, minY, maxX, maxY)
    }

    /** The middle of the points, as seen from the middle of the earth, so that poles and edges don't matter. */
    private fun middleOf(points: DoubleArray): DoubleArray {
        var x = 0.0
        var y = 0.0
        var z = 0.0
        for (i in points.indices step 2) {
            val longitude = points[i] * PI / 180
            val latitude = points[i + 1] * PI / 180
            x += cos(latitude) * cos(longitude)
            y += cos(latitude) * sin(longitude)
            z += sin(latitude)
        }
        val across = hypot(x, y)
        if (hypot(across, z) < 1e-6 * points.size) return doubleArrayOf(points[0], points[1])
        return doubleArrayOf(kotlin.math.atan2(y, x) * 180 / PI, kotlin.math.atan2(z, across) * 180 / PI)
    }

    private companion object {
        /** While the zoom moves, symbols may be this much too large or too small. */
        const val MAX_CHANGE = 1.4

        /** A smaller symbol is only a spot, so its outline is enough. */
        const val TINY = 12.0

        /** The names of smaller symbols would only cover each other. */
        const val NAMED = 48.0

        /** Symbols wider than this many screens are only drawn around the screen. */
        const val CLIP_SCREENS = 3

        const val FRAME_MILLIS = 6.0

        /** A file with thousands of symbols must not stop the map. */
        const val MOST_MILLIS = 80.0
        const val MAX_STEPS = 2000

        /** Metres. Such a symbol can reach to the near side of the globe with its middle on the far side. */
        const val LARGE = 500_000.0
    }
}
