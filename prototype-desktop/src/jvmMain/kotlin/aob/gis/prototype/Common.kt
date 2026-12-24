package aob.gis.prototype

import aob.gis.drawing.DrawingTool
import aob.gis.map.AwtLabelFont
import aob.gis.raster.ByteSource
import aob.gis.raster.FileSource
import aob.gis.raster.MemorySource
import aob.gis.symbols.JavaSymbolSource
import java.awt.Font
import java.io.File
import kotlin.math.hypot
import kotlin.math.roundToInt

internal const val WINDOW_WIDTH = 1280
internal const val WINDOW_HEIGHT = 800
internal const val HELP = "M measures the speed, keys 1 to 6 change the projection, 0 shows the whole map, W switches the 3D globe, S switches symbols, H heading lines, L labels (where they fit, all, none), G groups, B the next background, T terrain, " +
    "D draws shapes (next tool), Enter ends one, Escape cancels, Delete removes, Z and Y undo and redo, X adds examples, " +
    "+ and - the number of items, . and , their update rate"

/** Creates the demo with labels and symbols. */
internal fun createDemo(width: Int, height: Int, pixelRatio: Float): Demo {
    val font = AwtLabelFont(Font(Font.SANS_SERIF, Font.PLAIN, (12 * pixelRatio).roundToInt()))
    return Demo(loadLand(), width = width, height = height, labelFont = font, pixelRatio = pixelRatio)
        .also {
            it.showSymbols(JavaSymbolSource())
            it.showsHeadings = true
        }
}

internal fun Demo.switchSymbols(): Unit = if (showsSymbols) showArrows() else showSymbols(JavaSymbolSource())

internal fun Demo.switchLabels() {
    labelMode = when (labelMode) {
        LabelMode.WHERE_THEY_FIT -> LabelMode.ALL
        LabelMode.ALL -> LabelMode.NONE
        LabelMode.NONE -> LabelMode.WHERE_THEY_FIT
    }
}

private val ITEM_COUNTS =
    listOf(100, 1_000, 10_000, 25_000, 50_000, Demo.ITEM_COUNT, 200_000, 500_000, Demo.MAX_ITEM_COUNT)
private val UPDATE_RATES = listOf(0.0, 0.1, 0.2, 0.5, 1.0, 2.0, 5.0, 10.0, 30.0, Demo.MAX_UPDATES_PER_SECOND)

/** Keys that change the load while the map is running. */
internal fun Demo.debugKey(key: Char) {
    when (key) {
        '+', '=' -> ITEM_COUNTS.firstOrNull { it > itemCount }?.let { itemCount = it }
        '-' -> ITEM_COUNTS.lastOrNull { it < itemCount }?.let { itemCount = it }
        '.' -> UPDATE_RATES.firstOrNull { it > feed.updatesPerSecond }?.let { feed.updatesPerSecond = it }
        ',' -> UPDATE_RATES.lastOrNull { it < feed.updatesPerSecond }?.let { feed.updatesPerSecond = it }
    }
}

/** What a key does for drawing. */
internal enum class DrawingKey { NEXT_TOOL, FINISH, CANCEL, REMOVE, UNDO, REDO, EXAMPLES }

internal fun Demo.drawingKey(key: DrawingKey) {
    val editor = drawing.editor
    when (key) {
        DrawingKey.NEXT_TOOL -> {
            drawing.isActive = true
            editor.tool = DrawingTool.entries[(editor.tool.ordinal + 1) % DrawingTool.entries.size]
        }
        DrawingKey.FINISH -> editor.finish()
        // First the unfinished shape, then the tool, then drawing itself.
        DrawingKey.CANCEL -> when {
            editor.isDrawing -> editor.cancel()
            editor.tool != DrawingTool.SELECT -> editor.tool = DrawingTool.SELECT
            else -> drawing.isActive = false
        }
        DrawingKey.REMOVE -> editor.remove(editor.selected)
        DrawingKey.UNDO -> editor.undo()
        DrawingKey.REDO -> editor.redo()
        DrawingKey.EXAMPLES -> drawing.addExamples()
    }
}

/** Drags the map, or the label that the drag starts on. A right click switches one label on or off. */
internal class PointerInput(private val demo: Demo) {
    private var dragging = false
    private var x = 0.0
    private var y = 0.0
    private var pressX = 0.0
    private var pressY = 0.0

    /** True while the press can still become a click: a hand is never quite still. */
    private var isClick = false

    /** True while a drag belongs to the drawing. */
    private var draws = false

    fun press(x: Double, y: Double) {
        dragging = true
        this.x = x
        this.y = y
        pressX = x
        pressY = y
        isClick = true
        if (demo.drawing.isActive) {
            draws = demo.drawing.editor.pointerDown(x.toFloat(), y.toFloat())
            return
        }
        demo.labels?.startDrag(x.toFloat(), y.toFloat())
    }

    fun release() {
        dragging = false
        draws = false
        // A double click puts a label back.
        demo.labels?.endDrag((System.nanoTime() / 1_000_000).toInt())
        if (demo.drawing.isActive) demo.drawing.editor.pointerUp(x.toFloat(), y.toFloat())
    }

    fun move(deltaX: Double, deltaY: Double) {
        x += deltaX
        y += deltaY
        if (demo.drawing.isActive) demo.drawing.editor.pointerMove(x.toFloat(), y.toFloat())
        if (!dragging || draws) return
        val labels = demo.labels
        if (labels != null && labels.draggedItem >= 0) {
            if (isClick && hypot(x - pressX, y - pressY) < CLICK_PIXELS) return
            isClick = false
            labels.dragTo(x.toFloat(), y.toFloat())
        } else {
            demo.scene.view.pan(deltaX, deltaY)
        }
    }

    private companion object {
        const val CLICK_PIXELS = 5
    }

    /** The map shows the height under the pointer. */
    fun hover(x: Double, y: Double) = demo.terrain.pointAt(x, y)

    fun rightClick(x: Double, y: Double, nowMillis: Int) {
        if (demo.drawing.isActive) {
            demo.drawing.editor.removePointAt(x.toFloat(), y.toFloat())
            return
        }
        val labels = demo.labels ?: return
        val item = demo.itemAt(x.toFloat(), y.toFloat(), nowMillis)
        if (item >= 0) labels.setEnabled(item, !labels.isEnabled(item))
    }
}

internal fun loadLand(): ByteArray = loadResource("/land.geojson")

internal fun loadResource(name: String): ByteArray =
    checkNotNull(Demo::class.java.getResourceAsStream(name)) { "$name is missing" }.use { it.readBytes() }

/** Opens the map file that was named on the command line, if there is one. */
internal fun Demo.openFile(args: Array<String>) {
    val file = args.firstOrNull { !it.startsWith("--") }?.let(::File) ?: return
    val problem = openFiles(listOf(file))
    if (problem.isNotEmpty()) System.err.println(problem)
}

/**
 * Opens a map file, or DTED files. A folder can have any number of DTED files, also in folders
 * inside it. Returns what went wrong, or an empty text.
 */
internal fun Demo.openFiles(files: List<File>): String {
    val terrain = files.flatMap { it.walk() }.filter { Terrain.isDted(it.name) }.distinct().sorted()
    if (terrain.isNotEmpty()) terrain(terrain.map { it.name to FileSource(it) }, "")
    val map = files.firstOrNull { it.isFile && !Terrain.isDted(it.name) }
    if (map != null) background.open(map.name, FileSource(map))
    return if (terrain.isEmpty() && map == null) "${files.joinToString()} has no DTED files" else ""
}

private fun Demo.terrain(files: List<Pair<String, ByteSource>>, credit: String) {
    terrain.look = TerrainLook.RELIEF
    terrain.open(files, credit)
}

/** Shows the terrain in the next way. */
internal fun Demo.nextTerrain() = chooseTerrain(TerrainLook.entries[(terrain.look.ordinal + 1) % TerrainLook.entries.size])

/** The first time, it loads the terrain that comes with the demo. */
internal fun Demo.chooseTerrain(look: TerrainLook) {
    if (terrain.isEmpty && look != TerrainLook.HIDDEN) {
        val files = Terrain.SAMPLE.map { it to MemorySource(loadResource("/terrain/$it")) }
        terrain(files, Terrain.SAMPLE_CREDIT)
    }
    terrain.look = look
}

internal fun Demo.nextBackground(pixelRatio: Float) =
    background.choose((Background.NAMES.indexOf(background.name) + 1) % Background.NAMES.size, pixelRatio)

/** Items, projection, background with its credit, and what went wrong, for the title or the toolbar of the window. */
internal fun Demo.describe(): String =
    listOf("$itemCount items", "${feed.updatesPerSecond} updates/s each", projectionName,
        if (drawing.isActive) "drawing: ${drawing.editor.tool.name.lowercase().replace('_', ' ')}" else "",
        background.name, background.attribution, background.problem, terrain.heightText, terrain.credit, terrain.problem)
        .filter { it.isNotEmpty() && it != "None" }.joinToString(", ")

/** Milliseconds since the program started. */
internal class Clock {
    private val start = System.nanoTime()
    fun millis(): Double = (System.nanoTime() - start) / 1e6
}
