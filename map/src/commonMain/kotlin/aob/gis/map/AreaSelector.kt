package aob.gis.map

import aob.gis.projection.Projection
import kotlin.math.hypot
import kotlin.math.round

/** How the user draws the area of an [AreaSelector]. */
public enum class AreaTool {
    /** Drag from corner to corner. */
    BOX,

    /** Drag from the centre outwards. */
    CIRCLE,

    /** Click for each corner, and on the first or the last one again to finish. Dragging moves the map. */
    POLYGON,
}

/**
 * Lets the user draw an area with the pointer, to select the items inside it. Set it as
 * [MapScene.areaSelector], which draws the outline while it grows.
 *
 * Pixels count from the top left of the screen. The app decides what to do with an area, for example with
 * [MapScene.itemsIn]:
 *
 * ```kotlin
 * val selector = AreaSelector(scene, onArea = { selection.pick(scene.itemsIn(it, nowMillis)) })
 * scene.areaSelector = selector
 * ```
 *
 * @param pixelScale the pixel ratio of the screen.
 * @param onArea gets each finished area.
 * @param onClick gets the pixel of a click that is not part of an area.
 */
public class AreaSelector(
    private val scene: MapScene,
    private val pixelScale: Float = 1f,
    rgb: Int = 0xFFD166,
    private val onArea: (ScreenArea) -> Unit,
    private val onClick: (x: Float, y: Float) -> Unit = { _, _ -> },
) {
    /** Changing it drops an unfinished area. */
    public var tool: AreaTool = AreaTool.BOX
        set(value) {
            cancel()
            field = value
        }

    /** How far from a corner a click may be to finish a polygon, times the pixel ratio. */
    public var touchRadius: Float = 8f

    private var isPressed = false

    /** The pointer moved too far for a click. */
    private var isDrag = false
    private var pressX = 0f
    private var pressY = 0f
    private var pointerX = 0f
    private var pointerY = 0f

    // The corners of a polygon stay where they are on the map. On a flat map, they are projected metres, which
    // also works beyond its edges, and on the globe longitude and latitude.
    private var corners = DoubleArray(32)

    /** Number of corners of the unfinished polygon. */
    public var cornerCount: Int = 0
        private set
    private var projection: Projection? = null
    private var isOnGlobe = false

    private val color = opaque(rgb)

    /** The outline, in the layout of [ItemLabels.quads]. */
    internal var quads = IntArray(0)
        private set
    internal var quadCount = 0
        private set

    /** True while there is an unfinished area. */
    public val isSelecting: Boolean get() = cornerCount > 0 || (isPressed && isDrag && tool != AreaTool.POLYGON)

    /** Returns true if the drag that follows belongs to the area, and false if it should move the map. */
    public fun pointerDown(x: Float, y: Float): Boolean {
        isPressed = true
        isDrag = false
        pressX = x
        pressY = y
        pointerX = x
        pointerY = y
        return tool != AreaTool.POLYGON
    }

    /** Call it for every move, pressed or not. */
    public fun pointerMove(x: Float, y: Float) {
        pointerX = x
        pointerY = y
        if (isPressed && hypot(x - pressX, y - pressY) >= CLICK_PIXELS * pixelScale) isDrag = true
    }

    public fun pointerUp(x: Float, y: Float) {
        if (!isPressed) return
        pointerMove(x, y)
        val area = if (isDrag) draggedArea() else null
        val isClick = !isDrag
        isPressed = false
        isDrag = false
        when {
            area != null -> onArea(area)
            !isClick -> return
            tool == AreaTool.POLYGON -> addCorner(pressX, pressY)
            else -> onClick(pressX, pressY)
        }
    }

    /** Forgets the press, for example because a second finger came down. The corners of a polygon stay. */
    public fun pointerCancel() {
        isPressed = false
        isDrag = false
    }

    /** Closes the polygon. Returns false if it has fewer than three corners. */
    public fun finish(): Boolean {
        val points = cornerPixels()
        if (points.size < 6) return false
        cornerCount = 0
        onArea(ScreenPolygon(points))
        return true
    }

    /** Takes back the last corner of a polygon. Returns false if there is none. */
    public fun removeLastCorner(): Boolean {
        if (cornerCount == 0) return false
        cornerCount--
        return true
    }

    /** Drops the unfinished area. */
    public fun cancel() {
        pointerCancel()
        cornerCount = 0
    }

    private fun draggedArea(): ScreenArea? = when (tool) {
        AreaTool.BOX -> ScreenBox(pressX, pressY, pointerX, pointerY)
        AreaTool.CIRCLE -> ScreenCircle(pressX, pressY, hypot(pointerX - pressX, pointerY - pressY))
        AreaTool.POLYGON -> null
    }

    private fun addCorner(x: Float, y: Float) {
        val points = cornerPixels()
        val radius = touchRadius * pixelScale
        fun isAt(corner: Int) = hypot(points[2 * corner] - x, points[2 * corner + 1] - y) <= radius
        if (cornerCount > 0 && (isAt(cornerCount - 1) || (cornerCount > 2 && isAt(0)))) {
            finish()
            return
        }
        val view = scene.view
        var cornerX = shift(view) + view.centerX + (x - view.width / 2.0) * view.metresPerPixel
        var cornerY = view.centerY + (view.height / 2.0 - y) * view.metresPerPixel
        if (view.isGlobe) {
            // Next to the globe, the nearest place on its edge.
            val right = x - view.width / 2.0
            val down = y - view.height / 2.0
            val share = minOf(1.0, view.globeRadius * EDGE / maxOf(hypot(right, down), 1e-9))
            val place = view.toGeographic(view.width / 2.0 + right * share, view.height / 2.0 + down * share)
            // The map is changing between flat and round.
            if (place[0].isNaN()) return
            cornerX = place[0]
            cornerY = place[1]
        }
        if (cornerCount == 0) {
            projection = view.projection
            isOnGlobe = view.isGlobe
        }
        if (2 * cornerCount == corners.size) corners = corners.copyOf(corners.size * 2)
        corners[2 * cornerCount] = cornerX
        corners[2 * cornerCount + 1] = cornerY
        cornerCount++
    }

    /** Where the corners are on the screen now. In another projection, their area would be another one, so it ends. */
    private fun cornerPixels(): FloatArray {
        val view = scene.view
        if (view.projection !== projection || view.isGlobe != isOnGlobe) cornerCount = 0
        val points = FloatArray(2 * cornerCount)
        if (cornerCount == 0) return points
        if (view.isGlobe) {
            for (i in 0 until cornerCount) globePixel(view, i, points)
            return points
        }
        val shift = shift(view)
        for (i in 0 until cornerCount) {
            points[2 * i] = (view.width / 2.0 + (corners[2 * i] - shift - view.centerX) / view.metresPerPixel).toFloat()
            points[2 * i + 1] = (view.height / 2.0 - (corners[2 * i + 1] - view.centerY) / view.metresPerPixel).toFloat()
        }
        return points
    }

    /**
     * How far the whole polygon moves to the left, in projected metres, to be on the copy of the world that is
     * on the screen.
     */
    private fun shift(view: MapView): Double {
        if (cornerCount == 0 || view.isGlobe || !view.projection.wrapsAround) return 0.0
        val world = view.projection.bounds.width
        return world * round((corners[0] - view.centerX) / world)
    }

    private fun globePixel(view: MapView, corner: Int, points: FloatArray) {
        val camera = GlobeCamera(view)
        val east = corners[2 * corner] * GlobeCamera.DEGREES - view.centerX / GlobeCamera.EARTH_RADIUS
        val north = corners[2 * corner + 1] * GlobeCamera.DEGREES - view.centerY / GlobeCamera.EARTH_RADIUS
        val isSeen = camera.locate(east, north)
        // A corner that has turned to the far side stays at the edge.
        val share = if (isSeen) 1.0 else camera.radius / maxOf(hypot(camera.x, camera.y), 1e-9)
        points[2 * corner] = (view.width / 2.0 + camera.x * share).toFloat()
        points[2 * corner + 1] = (view.height / 2.0 - camera.y * share).toFloat()
    }

    /** Works out the outline for a frame. */
    internal fun build() {
        quadCount = 0
        if (isPressed && isDrag) draggedArea()?.let { return addOutline(it.outline, isClosed = true) }
        val points = cornerPixels()
        if (points.isEmpty()) return
        // The next side follows the pointer.
        addOutline(points + floatArrayOf(pointerX, pointerY), isClosed = points.size >= 4)
        for (i in points.indices step 2) addCornerMark(points[i], points[i + 1], isFirst = i == 0)
    }

    private fun addOutline(points: FloatArray, isClosed: Boolean) {
        // A dark edge, so that the line can be seen on any map.
        for ((width, lineColor) in listOf(LINE_WIDTH + 2 to EDGE_COLOR, LINE_WIDTH to color)) {
            for (i in points.indices step 2) {
                val next = (i + 2) % points.size
                if (next != 0 || isClosed) addLine(points[i], points[i + 1], points[next], points[next + 1], width * pixelScale, lineColor)
            }
        }
    }

    private fun addCornerMark(x: Float, y: Float, isFirst: Boolean) {
        // The first one is larger, because a click there closes the polygon.
        val size = (if (isFirst) FIRST_CORNER else CORNER) * pixelScale
        addSquare(x, y, size + 2 * pixelScale, EDGE_COLOR)
        addSquare(x, y, size, color)
    }

    private fun addSquare(x: Float, y: Float, size: Float, color: Int) =
        addQuad(x - size / 2, y + size / 2, size, 0f, 0f, size, color)

    private fun addLine(fromX: Float, fromY: Float, toX: Float, toY: Float, width: Float, color: Int) {
        val length = hypot(toX - fromX, toY - fromY)
        if (length < 1e-3f) return
        val alongX = (toX - fromX) / length
        val alongY = (toY - fromY) / length
        val half = width / 2
        // Half a width longer at both ends, which fills the corners.
        addQuad(
            fromX - alongX * half - alongY * half, fromY - alongY * half + alongX * half,
            alongX * (length + width), -alongY * (length + width), alongY * width, alongX * width, color,
        )
    }

    /** From a pixel of the screen, with two edges for which up is positive. */
    private fun addQuad(x: Float, y: Float, alongX: Float, alongY: Float, upX: Float, upY: Float, color: Int) {
        if ((quadCount + 1) * ItemLabels.QUAD_SIZE > quads.size) quads = quads.copyOf(maxOf(quads.size * 2, 64 * ItemLabels.QUAD_SIZE))
        val at = quadCount++ * ItemLabels.QUAD_SIZE
        quads[at] = (x - scene.view.width / 2f).toRawBits()
        quads[at + 1] = (scene.view.height / 2f - y).toRawBits()
        quads[at + 2] = alongX.toRawBits()
        quads[at + 3] = alongY.toRawBits()
        quads[at + 4] = upX.toRawBits()
        quads[at + 5] = upY.toRawBits()
        quads[at + 6] = 0
        quads[at + 7] = color
    }

    private companion object {
        /** A hand is never quite still, so a few pixels are still a click. */
        const val CLICK_PIXELS = 5f
        const val LINE_WIDTH = 2f
        const val CORNER = 7f
        const val FIRST_CORNER = 11f

        /** Just inside the edge of the globe, where every pixel has a place. */
        const val EDGE = 0.9999
        val EDGE_COLOR = opaque(0x0B1A24)

        /** Red first in memory, and opaque. */
        fun opaque(rgb: Int): Int = (0xFF shl 24) or ((rgb and 0xFF) shl 16) or (rgb and 0xFF00) or (rgb shr 16 and 0xFF)
    }
}
