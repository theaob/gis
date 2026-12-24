package aob.gis.drawing

import aob.gis.map.CorridorForm
import aob.gis.map.EllipseForm
import aob.gis.map.LineDash
import aob.gis.map.LineForm
import aob.gis.map.MapScene
import aob.gis.map.PointForm
import aob.gis.map.PolygonForm
import aob.gis.map.RectangleForm
import aob.gis.map.SectorForm
import aob.gis.map.Shape
import aob.gis.map.ShapeForm
import aob.gis.map.ShapeLayer
import aob.gis.map.ShapeStyle
import aob.gis.map.ShapeSymbol
import aob.gis.map.SymbolSketch
import aob.gis.projection.Geodesic
import kotlin.math.hypot

/** What the pointer does on the map. */
public enum class DrawingTool {
    /** Selects shapes, and changes the selected one with its handles. */
    SELECT,

    /** One click. */
    POINT,

    /** A click for each point. A click on the last point ends it. */
    LINE,

    /** Like [LINE], with an arrowhead at the end. */
    ARROW,

    /** Like [LINE], for an area. A click on the first point closes it as well. */
    POLYGON,

    /** Like [LINE], for a strip with a width. */
    CORRIDOR,

    /** Drag along the line. */
    FREEHAND_LINE,

    /** Drag around the area. */
    FREEHAND_AREA,

    /** Drag from corner to corner. */
    RECTANGLE,

    /** Drag from the centre to the edge. */
    CIRCLE,

    /** Drag from the centre to a corner of the box around it. */
    ELLIPSE,

    /** Drag from the centre to the middle of the arc. */
    SECTOR,
}

/**
 * Lets a user draw shapes on a [layer] and change them, with undo and redo.
 *
 * Pass on the pointer in pixels: [pointerDown], [pointerMove] and [pointerUp]. If [pointerDown]
 * returns false, the editor has no use for a drag, and the app can move the map with it. A press
 * that doesn't move is a click. Pass a right click to [secondClick], and let Escape call [cancel].
 *
 * It must run on the thread that draws. Changes that an app makes to the layer by itself are not
 * part of the history. Use [add], [change] and [remove] of the editor for those that should be.
 *
 * @param touchRadius how far from a line or a handle the pointer may be, in pixels, before
 * [ShapeLayer.pixelScale]. A finger needs about 20.
 */
public class ShapeEditor(
    private val scene: MapScene,
    public val layer: ShapeLayer,
    public var touchRadius: Float = 8f,
) {
    private class Change(val id: Int, val index: Int, val before: Shape?, val after: Shape?)

    /** Shows the shape that is being drawn, and the handles of the selected one. */
    private val overlay = ShapeLayer(aboveItems = true)

    private val undoable = ArrayList<Change>()
    private val redoable = ArrayList<Change>()

    /** The active tool. Changing it drops an unfinished shape. */
    public var tool: DrawingTool = DrawingTool.SELECT
        set(value) {
            if (field == value && newSymbol == null) return
            cancel()
            field = value
            newSymbol = null
            if (value != DrawingTool.SELECT) select(-1)
        }

    private var newSymbol: ShapeSymbol? = null

    /**
     * Draws the new shapes, for example as military lines. Setting it also chooses the tool that fits it,
     * and the drawing ends by itself at the last point that it can have. Choosing a [tool] drops it.
     */
    public var symbol: ShapeSymbol?
        get() = newSymbol
        set(value) {
            val before = newSymbol
            if (value == before) return
            if (value == null) {
                tool = DrawingTool.SELECT
                return
            }
            // Another colour or name must not drop the points so far.
            val fits = before != null && before.sketch == value.sketch && before.minPoints == value.minPoints &&
                before.maxPoints == value.maxPoints
            if (!fits) tool = toolFor(value.sketch)
            newSymbol = value
            refresh()
        }

    /** True to keep a drawing tool after a shape is finished. Otherwise [SELECT][DrawingTool.SELECT] follows. */
    public var keepTool: Boolean = false

    /** The look of new shapes. Lines only use its line. */
    public var style: ShapeStyle = ShapeStyle()

    /** Draws new lines and polygons along the shortest way over the earth. */
    public var greatCircle: Boolean = false

    /** Number of the selected shape, or -1. */
    public var selected: Int = -1
        private set
        get() = if (field >= 0 && layer[field] == null) -1 else field

    /** Called after a shape was added, changed or removed, and after the selection or the tool changed. */
    public var onChange: () -> Unit = {}

    /** True while a shape is being drawn. */
    public val isDrawing: Boolean get() = sketch.isNotEmpty()

    /** The unfinished shape as the map shows it, up to the pointer, or null. */
    public val unfinishedForm: ShapeForm? get() = sketchForm(final = false)

    /** Goes up each time that the handles or the unfinished shape are drawn again. */
    internal val revision: Int get() = overlay.version

    public val canUndo: Boolean get() = sketch.isNotEmpty() || undoable.isNotEmpty()
    public val canRedo: Boolean get() = redoable.isNotEmpty()

    // The points of an unfinished shape.
    private val sketch = ArrayList<Double>()
    private val hover = DoubleArray(2)
    private var hasHover = false

    // The current press.
    private var isDown = false
    private var hasMoved = false
    private var downX = 0f
    private var downY = 0f
    private val downPlace = DoubleArray(2)

    // What a press took hold of in the selected shape.
    private var heldHandle: Handle? = null
    private var isMovingShape = false
    private var beforeDrag: Shape? = null

    init {
        overlay.pixelScale = layer.pixelScale
        overlay.shownWith = layer
        scene.addShapes(overlay)
    }

    /** Takes the handles off the map. The shapes stay. */
    public fun close() {
        cancel()
        scene.removeShapes(overlay)
    }

    // ---- Pointer

    /** Returns true if the editor uses the drag that may follow, and false to let the map move. */
    public fun pointerDown(pixelX: Float, pixelY: Float): Boolean {
        val place = placeAt(pixelX, pixelY)
        isDown = true
        hasMoved = false
        downX = pixelX
        downY = pixelY
        heldHandle = null
        isMovingShape = false
        if (place == null) return false
        place.copyInto(downPlace)
        return when (tool) {
            DrawingTool.SELECT -> {
                val shape = layer[selected]
                if (shape != null) {
                    heldHandle = handleAt(shape, pixelX, pixelY)
                    isMovingShape = heldHandle == null &&
                        scene.shapeAt(layer, pixelX, pixelY, reach) == selected
                    beforeDrag = shape
                }
                heldHandle != null || isMovingShape
            }
            in DRAG_TOOLS -> {
                sketch.clear()
                addToSketch(place)
                true
            }
            else -> false
        }
    }

    public fun pointerMove(pixelX: Float, pixelY: Float) {
        if (isDown && !hasMoved) {
            // A finger is never quite still.
            hasMoved = hypot(pixelX - downX, pixelY - downY) > reach / 2
            if (!hasMoved) return
        }
        val place = placeAt(pixelX, pixelY)
        if (place == null) {
            hasHover = false
            return
        }
        if (!isDown || tool in DRAG_TOOLS) {
            place.copyInto(hover)
            hasHover = true
        }
        when {
            isDown && tool == DrawingTool.SELECT -> dragSelected(place)
            isDown && tool in FREEHAND_TOOLS && sketch.isNotEmpty() -> {
                val last = scene.view.toPixel(sketch[sketch.size - 2], sketch[sketch.size - 1])
                if (hypot(last[0] - pixelX, last[1] - pixelY) >= FREEHAND_STEP * layer.pixelScale) addToSketch(place)
            }
        }
        if (isDrawing) refresh()
    }

    public fun pointerUp(pixelX: Float, pixelY: Float) {
        if (!isDown) return
        pointerMove(pixelX, pixelY)
        isDown = false
        val clicked = !hasMoved
        when {
            tool == DrawingTool.SELECT -> {
                val before = beforeDrag
                if (clicked) {
                    if (heldHandle == null) select(scene.shapeAt(layer, pixelX, pixelY, reach))
                } else if (before != null && (heldHandle != null || isMovingShape)) {
                    val after = layer[selected]
                    if (after != null && after != before) record(Change(selected, layer.indexOf(selected), before, after))
                }
            }
            tool in DRAG_TOOLS -> if (clicked) cancel() else finish()
            clicked -> click(pixelX, pixelY)
        }
        heldHandle = null
        isMovingShape = false
        beforeDrag = null
        hasHover = hasHover && isDrawing
        refresh()
    }

    /** Gives up the current press, for example when a second finger starts to zoom the map. */
    public fun pointerCancel() {
        if (!isDown) return
        dropPress()
        if (tool in DRAG_TOOLS) cancel() else refresh()
    }

    /** Forgets the press, and puts a shape back that it has dragged. Returns true if there was one. */
    private fun dropPress(): Boolean {
        val before = beforeDrag
        val hasDragged = isDown && hasMoved && before != null && (heldHandle != null || isMovingShape) && layer[selected] != null
        if (hasDragged) layer[selected] = checkNotNull(before)
        isDown = false
        heldHandle = null
        isMovingShape = false
        beforeDrag = null
        return hasDragged
    }

    /**
     * What a right click does. It ends an unfinished shape with the points so far, or drops it if they are
     * too few. The place of the click is not one of them. In [SELECT][DrawingTool.SELECT], it removes the
     * point of the selected shape under it, like [removePointAt].
     *
     * Returns false if a drawing tool is chosen but nothing is drawn yet. An app can then put the tool away.
     */
    public fun secondClick(pixelX: Float, pixelY: Float): Boolean {
        if (isDrawing) {
            val isOnlyPressed = tool in DRAG_TOOLS && !hasMoved
            dropPress()
            if (isOnlyPressed || finish() < 0) cancel()
            return true
        }
        dropPress()
        if (tool != DrawingTool.SELECT) return false
        removePointAt(pixelX, pixelY)
        return true
    }

    private fun click(pixelX: Float, pixelY: Float) {
        val place = placeAt(pixelX, pixelY) ?: return
        if (tool == DrawingTool.POINT) {
            addToSketch(place)
            finish()
            return
        }
        val points = sketch.size / 2
        if (points >= 1 && isNear(sketch[sketch.size - 2], sketch[sketch.size - 1], pixelX, pixelY)) {
            // One more click on the last point. With too few points the drawing goes on.
            finish()
            return
        }
        if (tool == DrawingTool.POLYGON && points >= leastPoints(3) && isNear(sketch[0], sketch[1], pixelX, pixelY)) {
            finish()
            return
        }
        addToSketch(place)
        if (points + 1 == newSymbol?.maxPoints) finish() else onChange()
    }

    private fun leastPoints(ofForm: Int): Int = maxOf(ofForm, newSymbol?.minPoints ?: 0)

    private fun addToSketch(place: DoubleArray) {
        sketch += place[0]
        sketch += place[1]
    }

    // ---- Commands

    /** Ends the drawing with the points so far. Returns the new shape, or -1 if it needs more points. */
    public fun finish(): Int {
        val form = sketchForm(final = true) ?: return -1
        val shape = Shape(form, sketchStyle(), greatCircle = greatCircle && (form is LineForm || form is PolygonForm), symbol = newSymbol)
        sketch.clear()
        hasHover = false
        val id = add(shape)
        if (!keepTool) {
            tool = DrawingTool.SELECT
            select(id)
        }
        refresh()
        return id
    }

    /** Drops an unfinished shape, or puts one back that is being dragged. Returns false if there was neither. */
    public fun cancel(): Boolean {
        val hasCancelled = dropPress() || isDrawing
        sketch.clear()
        hasHover = false
        refresh()
        if (hasCancelled) onChange()
        return hasCancelled
    }

    /** Selects a shape, or none with -1. */
    public fun select(id: Int) {
        val next = if (layer[id] == null) -1 else id
        if (next == selected) return
        selected = next
        refresh()
        onChange()
    }

    /** Adds a shape on top and returns its number. */
    public fun add(shape: Shape): Int {
        val id = layer.add(shape)
        record(Change(id, layer.indexOf(id), null, shape))
        return id
    }

    /** Replaces a shape, for example to change its style or text. */
    public fun change(id: Int, shape: Shape) {
        val before = requireNotNull(layer[id]) { "There is no shape $id" }
        if (before == shape) return
        layer[id] = shape
        record(Change(id, layer.indexOf(id), before, shape))
    }

    /** Returns false if there is no such shape. */
    public fun remove(id: Int): Boolean {
        val before = layer[id] ?: return false
        val index = layer.indexOf(id)
        layer.remove(id)
        record(Change(id, index, before, null))
        return true
    }

    /**
     * Removes the point of the selected shape at a pixel. Returns false if there is none, or if the
     * shape needs it.
     */
    public fun removePointAt(pixelX: Float, pixelY: Float): Boolean {
        val shape = layer[selected] ?: return false
        val handle = handleAt(shape, pixelX, pixelY) as? Handle.Vertex ?: return false
        if (pointsOf(shape.form) <= (shape.symbol?.minPoints ?: 0)) return false
        val form = withoutPoint(shape.form, handle) ?: return false
        change(selected, shape.copy(form = form))
        return true
    }

    /** Takes back the last point of an unfinished shape, or the last change. */
    public fun undo() {
        if (sketch.isNotEmpty()) {
            repeat(2) { sketch.removeAt(sketch.size - 1) }
            refresh()
            onChange()
            return
        }
        val change = undoable.removeLastOrNull() ?: return
        redoable += change
        apply(change, change.before)
    }

    /** Repeats the last change that was taken back. */
    public fun redo() {
        if (sketch.isNotEmpty()) return
        val change = redoable.removeLastOrNull() ?: return
        undoable += change
        apply(change, change.after)
    }

    /** Forgets all changes, for example after another file was opened. */
    public fun clearHistory() {
        undoable.clear()
        redoable.clear()
        onChange()
    }

    private fun apply(change: Change, shape: Shape?) {
        // The app may have changed the layer by itself since then.
        val exists = layer[change.id] != null
        when {
            shape == null -> layer.remove(change.id)
            exists -> layer[change.id] = shape
            else -> layer.insert(change.id, shape, change.index.coerceAtMost(layer.size))
        }
        if (tool == DrawingTool.SELECT) selected = if (shape != null) change.id else -1
        refresh()
        onChange()
    }

    private fun record(change: Change) {
        undoable += change
        if (undoable.size > MAX_HISTORY) undoable.removeAt(0)
        redoable.clear()
        refresh()
        onChange()
    }

    // ---- The unfinished shape

    private fun sketchStyle(): ShapeStyle = when (tool) {
        DrawingTool.ARROW -> style.copy(endArrow = true)
        DrawingTool.POINT -> style.copy(lineWidth = maxOf(style.lineWidth, POINT_SIZE))
        else -> style
    }

    /** The form with the points so far, and the pointer as one more unless it is [final]. */
    private fun sketchForm(final: Boolean): ShapeForm? {
        if (sketch.isEmpty()) return null
        val withPointer = hasHover && (!final || tool in DRAG_TOOLS)
        val points = if (withPointer) sketch.toDoubleArray() + hover else sketch.toDoubleArray()
        val count = points.size / 2
        val startX = points[0]
        val startY = points[1]
        val endX = points[points.size - 2]
        val endY = points[points.size - 1]
        if (final && tool !in DRAG_TOOLS && tool != DrawingTool.POINT && count < leastPoints(2)) return null
        fun radius() = Geodesic.between(startX, startY, endX, endY).distance
        return when (tool) {
            DrawingTool.SELECT -> null
            DrawingTool.POINT -> PointForm(startX, startY)
            DrawingTool.LINE, DrawingTool.ARROW, DrawingTool.FREEHAND_LINE -> if (count >= 2) LineForm(points) else null
            DrawingTool.POLYGON, DrawingTool.FREEHAND_AREA -> when {
                count >= 3 -> PolygonForm(listOf(points))
                count == 2 && !final -> LineForm(points)
                else -> null
            }
            DrawingTool.CORRIDOR -> if (count >= 2) CorridorForm(points, corridorWidth()) else null
            DrawingTool.RECTANGLE -> radius().takeIf { it > 0 && it <= 2 * MAX_RADIUS }
                ?.let { RectangleForm.between(startX, startY, endX, endY) }
            DrawingTool.CIRCLE -> radius().takeIf { it > 0 }?.let { EllipseForm(startX, startY, minOf(it, MAX_RADIUS)) }
            DrawingTool.ELLIPSE -> {
                val offset = offsetFrom(startX, startY, 0.0, hover)
                val least = scene.view.metresPerPixel
                EllipseForm(
                    startX, startY,
                    kotlin.math.abs(offset[0]).coerceIn(least, MAX_RADIUS), kotlin.math.abs(offset[1]).coerceIn(least, MAX_RADIUS),
                ).takeIf { radius() > 0 }
            }
            DrawingTool.SECTOR -> {
                val way = Geodesic.between(startX, startY, endX, endY)
                if (way.distance == 0.0) null else SectorForm(
                    startX, startY, 0.0, minOf(way.distance, MAX_RADIUS), (way.bearing - SECTOR_SWEEP / 2).mod(360.0), SECTOR_SWEEP,
                )
            }
        }
    }

    /** Wide enough to see at the scale of the map, and a round number. */
    private fun corridorWidth(): Double {
        val y = sketch[1]
        // At this latitude, one projected metre may be less than one on the ground.
        val a = scene.view.toPixel(sketch[0], y)
        val b = scene.view.toGeographic(a[0] + CORRIDOR_PIXELS * layer.pixelScale, a[1])
        val metres = Geodesic.between(sketch[0], y, b[0], b[1]).distance
        if (!(metres > 0)) return 1000.0
        var unit = 1.0
        while (unit * 10 <= metres) unit *= 10
        while (unit > metres) unit /= 10
        return minOf(unit * if (metres / unit >= 5) 5 else if (metres / unit >= 2) 2 else 1, MAX_RADIUS)
    }

    // ---- The selected shape

    private fun dragSelected(place: DoubleArray) {
        val before = beforeDrag ?: return
        val handle = heldHandle
        if (handle == null && !isMovingShape) return
        val form = if (handle != null) {
            dragHandle(before.form, handle, place, scene.view.metresPerPixel)
        } else {
            before.form.moved(downPlace, place)
        }
        layer[selected] = before.copy(form = form)
        refresh()
        onChange()
    }

    private fun handleAt(shape: Shape, pixelX: Float, pixelY: Float): Handle? {
        var nearest: Handle? = null
        var limit = (reach + HANDLE_SIZE / 2 * layer.pixelScale).toDouble()
        // Points come first in the list, and win where a middle handle is as near.
        for (handle in shownHandles(shape)) {
            val pixel = scene.view.toPixel(handle.longitude, handle.latitude)
            val distance = hypot(pixel[0] - pixelX, pixel[1] - pixelY)
            if (distance < limit) {
                limit = distance
                nearest = handle
            }
        }
        return nearest
    }

    /** Leaves out middle handles that lie too close to their points to be of use. */
    private fun shownHandles(shape: Shape): List<Handle> {
        val offset = ROTATE_PIXELS * layer.pixelScale * scene.view.metresPerPixel
        val isFull = shape.symbol.let { it != null && pointsOf(shape.form) >= it.maxPoints }
        return handlesOf(shape.form, offset).filter { handle ->
            if (handle !is Handle.Middle) return@filter true
            if (isFull) return@filter false
            val a = scene.view.toPixel(handle.fromLongitude, handle.fromLatitude)
            val b = scene.view.toPixel(handle.longitude, handle.latitude)
            hypot(a[0] - b[0], a[1] - b[1]) > 1.5 * HANDLE_SIZE * layer.pixelScale
        }
    }

    private fun isNear(longitude: Double, latitude: Double, pixelX: Float, pixelY: Float): Boolean {
        val pixel = scene.view.toPixel(longitude, latitude)
        return hypot(pixel[0] - pixelX, pixel[1] - pixelY) <= reach
    }

    private val reach: Float get() = touchRadius * layer.pixelScale

    private fun placeAt(pixelX: Float, pixelY: Float): DoubleArray? {
        val place = scene.view.toGeographic(pixelX.toDouble(), pixelY.toDouble())
        val back = scene.view.toPixel(place[0], place[1])
        // Beyond the edge of the map the way back leads somewhere else, or nowhere.
        val isOnMap = hypot(back[0] - pixelX, back[1] - pixelY) < 1.0
        if (!isOnMap) return null
        place[0] = place[0] - 360.0 * kotlin.math.round(place[0] / 360.0)
        return place
    }

    // ---- What is shown on top

    /**
     * Draws the handles again. The editor does this after each of its own changes. Call it before
     * each frame if the app changes the layer or the view, because some handles depend on the zoom.
     */
    public fun refresh() {
        overlay.pixelScale = layer.pixelScale
        overlay.clear()
        val drawn = sketchForm(final = false)
        if (drawn != null) {
            // With too few points for the symbol, a plain line shows where they are.
            val isReady = tool in DRAG_TOOLS || pointsOf(drawn) >= leastPoints(2)
            overlay.add(Shape(drawn, sketchStyle(), greatCircle = greatCircle, symbol = newSymbol.takeIf { isReady }))
        }
        if (isDrawing && tool !in DRAG_TOOLS) {
            for (i in sketch.indices step 2) addHandle(sketch[i], sketch[i + 1], isSmall = false)
        }
        val shape = layer[selected]
        if (shape != null) for (handle in shownHandles(shape)) {
            if (handle is Handle.Rotation) {
                val line = doubleArrayOf(handle.fromLongitude, handle.fromLatitude, handle.longitude, handle.latitude)
                overlay.add(Shape(LineForm(line), ShapeStyle(HANDLE_RGB, lineWidth = 1.5f, dash = LineDash.SOLID)))
            }
            addHandle(handle.longitude, handle.latitude, handle is Handle.Middle)
        }
    }

    private fun addHandle(longitude: Double, latitude: Double, isSmall: Boolean) {
        val size = if (isSmall) HANDLE_SIZE * 0.65f else HANDLE_SIZE
        val place = PointForm(longitude, latitude)
        overlay.add(Shape(place, ShapeStyle(HANDLE_BORDER_RGB, lineWidth = size + 3)))
        overlay.add(Shape(place, ShapeStyle(HANDLE_RGB, lineOpacity = if (isSmall) 0.8f else 1f, lineWidth = size)))
    }

    private fun pointsOf(form: ShapeForm): Int = when (form) {
        is LineForm -> form.points.size / 2
        is CorridorForm -> form.points.size / 2
        is PolygonForm -> form.rings()[0].size / 2
        else -> Int.MAX_VALUE
    }

    private fun toolFor(sketch: SymbolSketch): DrawingTool = when (sketch) {
        SymbolSketch.LINE -> DrawingTool.LINE
        SymbolSketch.AREA -> DrawingTool.POLYGON
        SymbolSketch.CORRIDOR -> DrawingTool.CORRIDOR
        SymbolSketch.RECTANGLE -> DrawingTool.RECTANGLE
        SymbolSketch.CIRCLE -> DrawingTool.CIRCLE
        SymbolSketch.ELLIPSE -> DrawingTool.ELLIPSE
        SymbolSketch.SECTOR -> DrawingTool.SECTOR
    }

    private companion object {
        val FREEHAND_TOOLS = setOf(DrawingTool.FREEHAND_LINE, DrawingTool.FREEHAND_AREA)
        val DRAG_TOOLS = FREEHAND_TOOLS +
            setOf(DrawingTool.RECTANGLE, DrawingTool.CIRCLE, DrawingTool.ELLIPSE, DrawingTool.SECTOR)

        const val HANDLE_SIZE = 9f
        const val HANDLE_RGB = 0xFFFFFF
        const val HANDLE_BORDER_RGB = 0x10212C
        const val ROTATE_PIXELS = 28f
        const val POINT_SIZE = 10f
        const val FREEHAND_STEP = 4f
        const val CORRIDOR_PIXELS = 40f
        const val SECTOR_SWEEP = 60.0
        const val MAX_HISTORY = 500
    }
}
