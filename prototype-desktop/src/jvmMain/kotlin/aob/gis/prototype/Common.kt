package aob.gis.prototype

import aob.gis.epsg.EpsgRegister
import aob.gis.epsg.load
import aob.gis.map.AwtLabelFont
import aob.gis.raster.ByteSource
import aob.gis.raster.FileSource
import aob.gis.raster.MemorySource
import aob.gis.symbols.JavaSymbolSource
import aob.gis.symbols.SymbolStandard
import java.awt.Font
import java.io.File
import kotlin.math.hypot
import kotlin.math.roundToInt

internal const val WINDOW_WIDTH = 1280
internal const val WINDOW_HEIGHT = 800

/** Creates the demo with labels and symbols. */
internal fun createDemo(width: Int, height: Int, pixelRatio: Float): Demo {
    val font = AwtLabelFont(Font(Font.SANS_SERIF, Font.PLAIN, (12 * pixelRatio).roundToInt()))
    val graphicFont = AwtLabelFont(Font("Arial", Font.BOLD, (12 * pixelRatio).roundToInt()))
    return Demo(loadLand(), width = width, height = height, labelFont = font, pixelRatio = pixelRatio, graphicFont = graphicFont)
        .also {
            val source = JavaSymbolSource()
            it.showSymbols(source)
            it.tactical.source = source
            it.showsHeadings = true
            it.coordinates.loadRegister = { EpsgRegister.load() }
            it.services.headers = mapOf("User-Agent" to "AoB-GIS-prototype (https://github.com/theaob/gis)")
        }
}

internal fun Demo.switchSymbols() = chooseSymbols((symbolChoice + 1) % Demo.SYMBOL_CHOICES.size)

/** @param index in [Demo.SYMBOL_CHOICES]. */
internal fun Demo.chooseSymbols(index: Int) {
    val next = SymbolStandard.entries.getOrNull(index) ?: return showArrows()
    standard = next
    if (!showsSymbols) showSymbols(symbolSource ?: JavaSymbolSource())
}

internal fun Demo.switchLabels() {
    labelMode = when (labelMode) {
        LabelMode.WHERE_THEY_FIT -> LabelMode.ALL
        LabelMode.ALL -> LabelMode.NONE
        LabelMode.NONE -> LabelMode.WHERE_THEY_FIT
    }
}

internal val ITEM_COUNTS =
    listOf(100, 1_000, 10_000, 25_000, 50_000, Demo.ITEM_COUNT, 200_000, 500_000, Demo.MAX_ITEM_COUNT)
internal val UPDATE_RATES = listOf(0.0, 0.1, 0.2, 0.5, 1.0, 2.0, 5.0, 10.0, 30.0, Demo.MAX_UPDATES_PER_SECOND)

/** Keys that change the load while the map is running. */
internal fun Demo.debugKey(key: Char) {
    when (key) {
        '+', '=' -> ITEM_COUNTS.firstOrNull { it > itemCount }?.let { itemCount = it }
        '-' -> ITEM_COUNTS.lastOrNull { it < itemCount }?.let { itemCount = it }
        '.' -> UPDATE_RATES.firstOrNull { it > feed.updatesPerSecond }?.let { feed.updatesPerSecond = it }
        ',' -> UPDATE_RATES.lastOrNull { it < feed.updatesPerSecond }?.let { feed.updatesPerSecond = it }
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

    /** True while a drag belongs to the active tool. */
    private var isTools = false

    fun press(x: Double, y: Double) {
        dragging = true
        this.x = x
        this.y = y
        pressX = x
        pressY = y
        isClick = true
        val tool = demo.activeTool
        if (tool != null) {
            isTools = tool.down(x.toFloat(), y.toFloat(), TOUCH_RADIUS)
            return
        }
        demo.labels?.startDrag(x.toFloat(), y.toFloat())
    }

    fun release() {
        if (!dragging) return
        dragging = false
        isTools = false
        // A double click puts a label back.
        demo.labels?.endDrag((System.nanoTime() / 1_000_000).toInt())
        demo.activeTool?.up(x.toFloat(), y.toFloat())
    }

    fun move(deltaX: Double, deltaY: Double) {
        x += deltaX
        y += deltaY
        demo.activeTool?.move(x.toFloat(), y.toFloat())
        if (!dragging || isTools) return
        // A click of a tool must not move the map.
        if (demo.activeTool != null && isClick) {
            if (hypot(x - pressX, y - pressY) < CLICK_PIXELS * demo.pixelRatio) return
            isClick = false
        }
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
        const val TOUCH_RADIUS = 8f
    }

    /** The map shows the height under the pointer, and a tool can show what a click would do. */
    fun hover(x: Double, y: Double) {
        demo.terrain.pointAt(x, y)
        demo.activeTool?.move(x.toFloat(), y.toFloat())
    }

    fun rightClick(x: Double, y: Double, nowMillis: Int) {
        if (demo.secondClick(x.toFloat(), y.toFloat())) return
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
 * Opens a map file, or DTED files and nautical charts. A folder can have any number of those, also in folders
 * inside it. Returns what went wrong, or an empty text.
 */
internal fun Demo.openFiles(files: List<File>): String {
    val terrain = files.flatMap { it.walk() }.filter { Terrain.isDted(it.name) }.distinct().sorted()
    if (terrain.isNotEmpty()) terrain(terrain.map { it.name to FileSource(it) }, "")
    val charts = files.flatMap { it.walk() }.filter { it.isFile && (Charts.isChart(it.name) || Charts.isZip(it.name)) }.distinct()
    if (charts.isNotEmpty()) this.charts.open(charts.map { it.name to FileSource(it) })
    val map = files.firstOrNull { it.isFile && !Terrain.isDted(it.name) && it !in charts }
    if (map != null) background.open(map.name, FileSource(map))
    return if (terrain.isEmpty() && charts.isEmpty() && map == null) "${files.joinToString()} has no DTED files or charts" else ""
}

private fun Demo.terrain(files: List<Pair<String, ByteSource>>, credit: String) {
    terrain.look = TerrainLook.RELIEF
    terrain.open(files, credit)
}

/** Shows the terrain in the next way. */
internal fun Demo.nextTerrain() = chooseTerrain(TerrainLook.entries[(terrain.look.ordinal + 1) % TerrainLook.entries.size])

/** The first time, it loads the terrain that comes with the demo. */
internal fun Demo.chooseTerrain(look: TerrainLook) {
    if (look != TerrainLook.HIDDEN) openSample()
    terrain.look = look
}

/** Starts the lines of sight, on the terrain that comes with the demo if there is no other. */
internal fun Demo.startSighting() {
    if (terrain.isEmpty) chooseTerrain(TerrainLook.RELIEF)
    use(sighting)
}

/** Shows contour lines, also without a coloured terrain. */
internal fun Demo.chooseContours(index: Int) {
    if (index != 0) openSample()
    terrain.contourChoice = index
}

/** Opens the terrain that comes with the demo, if there is no other. */
private fun Demo.openSample() {
    if (!terrain.isEmpty) return
    terrain.openIncluded(Terrain.SAMPLE.map { it to MemorySource(loadResource("/terrain/$it")) })
}

internal fun Demo.nextBackground(pixelRatio: Float) =
    background.choose((Background.NAMES.indexOf(background.name) + 1) % Background.NAMES.size, pixelRatio)

/** Items, projection, background with its credit, and what went wrong, for the title or the toolbar of the window. */
internal fun Demo.describe(): String =
    listOf("$itemCount items", "${feed.updatesPerSecond} updates/s each", projectionName,
        activeTool?.status.orEmpty(),
        background.name, background.attribution, background.problem, terrain.credit, terrain.problem, charts.problem)
        .filter { it.isNotEmpty() && it != "None" }.joinToString(", ")

/** Milliseconds since the program started. */
internal class Clock {
    private val start = System.nanoTime()
    fun millis(): Double = (System.nanoTime() - start) / 1e6
}
