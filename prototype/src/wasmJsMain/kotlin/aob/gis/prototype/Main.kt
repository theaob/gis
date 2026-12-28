@file:OptIn(kotlin.js.ExperimentalWasmJsInterop::class, kotlin.js.ExperimentalJsExport::class)

package aob.gis.prototype

import aob.gis.map.CanvasLabelFont
import aob.gis.map.MapRenderer
import aob.gis.map.WebGlDevice
import aob.gis.raster.BlobSource
import aob.gis.symbols.SymbolStandard
import aob.gis.symbols.loadSymbolSource
import kotlin.math.roundToInt

/*
 * The functions that index.html calls. The page owns the buttons, the pointer and the frame loop,
 * and everything on the map is drawn from here.
 */

internal lateinit var demo: Demo
    private set
private lateinit var renderer: MapRenderer
private var benchmark: Benchmark? = null
private var longRun: LongRun? = null
private var lastReport = ""
private var lastFrame = Double.NaN

internal val lastDraw get() = demo.nowMillis
private val terrainFiles = ArrayList<Pair<String, BlobSource>>()

private fun now(): Double = js("performance.now()")
private fun timeOfDay(): String = js("new Date().toTimeString().slice(0, 8)")
private fun devicePixelRatio(): Double = js("window.devicePixelRatio || 1")

/** @param gl a `WebGL2RenderingContext`. */
@JsExport
fun start(gl: JsAny, landGeoJson: String, itemCount: Int, width: Int, height: Int) {
    val ratio = devicePixelRatio().toFloat()
    demo = Demo(
        landGeoJson.encodeToByteArray(), itemCount, width, height, CanvasLabelFont(sizePixels = 12 * ratio), ratio,
        CanvasLabelFont("Arial, Helvetica, sans-serif", 12 * ratio, bold = true),
    )
    demo.labelMode = LabelMode.NONE
    renderer = MapRenderer(WebGlDevice(gl), demo.scene, Demo.BACKGROUND)
}

/** Draws one frame. [time] is the time that the browser gives to an animation frame. */
@JsExport
fun frame(time: Double, width: Int, height: Int, pixelRatio: Double) {
    val interval = time - lastFrame
    lastFrame = time
    val started = now()
    val running = benchmark
    demo.scene.view.resize(width, height)
    demo.background.update()
    demo.tools.forEach(MapTool::update)
    demo.terrain.update(started.toInt())
    demo.services.update(started.toInt())
    demo.charts.update(started.toInt())
    if (running != null) running.frameStarted(started, interval) else demo.stats.intervals.add(interval)
    val updated = now()
    longRun?.frameStarted(interval)
    val fed = now()
    demo.feed.advance(started, SimulatedFeed.LONGEST_MILLIS)
    demo.nowMillis = started.toInt()
    val drawn = now()
    renderer.draw(lastDraw, demo.itemSize(pixelRatio.toFloat()), demo.iconScale())
    val finished = now()
    longRun?.times?.let {
        it[LongRun.Part.UPDATE.ordinal] = updated - started
        it[LongRun.Part.FEED.ordinal] = drawn - fed
        it[LongRun.Part.DRAW.ordinal] = finished - drawn
    }
    val work = finished - started
    if (running != null) running.frameFinished(work) else demo.stats.work.add(work)
    running?.report?.let {
        lastReport = it
        benchmark = null
    }
}

@JsExport
fun changeProjection(index: Int): Unit = demo.changeProjection(index)

/** Bends the map into a 3D globe, or unfolds it into the flat map of before. */
@JsExport
fun showGlobe(on: Boolean) {
    demo.showsGlobe = on
}

@JsExport
fun isGlobe(): Boolean = demo.showsGlobe

/** Lets the map become a globe, or flat again, at once. For people who asked their computer for less motion. */
@JsExport
fun reduceMotion() {
    demo.globeMillis = 0
}

/** Names of the backgrounds, one per line. */
@JsExport
fun backgroundNames(): String = Background.NAMES.joinToString("\n")

@JsExport
fun chooseBackground(index: Int, pixelRatio: Double): Unit = demo.background.choose(index, pixelRatio.toFloat())

/** Shows a map file. @param file a `File` from the page. */
@JsExport
fun openFile(name: String, file: JsAny): Unit = demo.background.open(name, BlobSource(file))

@JsExport
fun backgroundName(): String = demo.background.name

@JsExport
fun backgroundCredit(): String = demo.background.attribution

@JsExport
fun backgroundProblem(): String = demo.background.problem

/** How terrain can be drawn, one name per line. */
@JsExport
fun terrainNames(): String = TerrainLook.entries.joinToString("\n") { it.title }

/** Detailed files that go with the terrain of the demo, one per line. */
@JsExport
fun terrainSample(): String = Terrain.SAMPLE.joinToString("\n")

@JsExport
fun chooseTerrain(index: Int) {
    demo.terrain.look = TerrainLook.entries[index]
}

@JsExport
fun terrainIndex(): Int = demo.terrain.look.ordinal

/** Adds a DTED file for the next [openTerrain]. @param file a `File` or `Blob`. */
@JsExport
fun addTerrainFile(name: String, file: JsAny) {
    terrainFiles += name to BlobSource(file)
}

/** Shows the files that were added. @param isSample true for the terrain that comes with the demo. */
@JsExport
fun openTerrain(isSample: Boolean) {
    if (isSample) demo.terrain.openIncluded(terrainFiles.toList()) else demo.terrain.open(terrainFiles.toList(), "")
    terrainFiles.clear()
}

/** The CSS gradient of the legend, and then its marks with their places from 0 to 1, one per line, such as `0.5 30°`. */
@JsExport
fun terrainLegend(): String = demo.terrain.legend?.let { legend ->
    val stops = legend.colors.joinToString { (place, rgb) -> "#${rgb.toString(16).padStart(6, '0')} ${place * 100}%" }
    (listOf("linear-gradient(to right, $stops)") + legend.marks.map { (place, text) -> "$place $text" }).joinToString("\n")
}.orEmpty()

/** The choices for contour lines, one per line. */
@JsExport
fun contourNames(): String = Terrain.CONTOURS.joinToString("\n")

@JsExport
fun chooseContours(index: Int) {
    demo.terrain.contourChoice = index
}

@JsExport
fun contourIndex(): Int = demo.terrain.contourChoice

/** What the contour lines show, or an empty text. */
@JsExport
fun contourText(): String = demo.terrain.contourText

@JsExport
fun terrainCredit(): String = demo.terrain.credit

@JsExport
fun terrainProblem(): String = demo.terrain.problem

/** Tells which pixel the pointer is on, for [terrainHeight]. */
@JsExport
fun pointAt(x: Double, y: Double): Unit = demo.terrain.pointAt(x, y)

/** The height under the pointer as text, or an empty text. */
@JsExport
fun terrainHeight(): String = demo.terrain.heightText

/** The slope under the pointer as text, or an empty text. */
@JsExport
fun terrainSlope(): String = demo.terrain.slopeText

@JsExport
fun projectionIndex(): Int = demo.projection

/** Loads the symbols and draws the items with them. [onDone] gets an empty text, or what went wrong. */
@JsExport
fun showSymbols(onDone: (String) -> Unit): Unit = loadSymbolSource(
    onReady = {
        demo.showSymbols(it)
        demo.tactical.source = demo.tactical.source ?: it
        onDone("")
    },
    onError = onDone,
)

/** Names of what the items can look like, one per line. The last one is not a standard. */
@JsExport
fun symbolChoices(): String = Demo.SYMBOL_CHOICES.joinToString("\n")

@JsExport
fun symbolChoice(): Int = demo.symbolChoice

/** Chooses the standard of symbols and of new tactical graphics, by its position in [symbolChoices]. */
@JsExport
fun setSymbolStandard(index: Int) {
    demo.standard = SymbolStandard.entries[index]
}

@JsExport
fun showArrows(): Unit = demo.showArrows()

/** Heading lines are hidden at first. */
@JsExport
fun showHeadings(on: Boolean) {
    demo.showsHeadings = on
}

/** Labels are hidden at first. @param mode 0 hides them, 1 shows those that fit, 2 shows all. */
@JsExport
fun showLabels(mode: Int) {
    demo.labelMode = LabelMode.entries[mode]
}

@JsExport
fun setItemCount(count: Int) {
    demo.itemCount = count
}

/** How often each item gets a new position. 0 stops the updates. */
@JsExport
fun setUpdateRate(perSecond: Double) {
    demo.feed.updatesPerSecond = perSecond
}

/** Updates of all items since the start. */
@JsExport
fun updateCount(): Double = demo.feed.updates.toDouble()

/** Labels in the last frame, without those that others cover. */
@JsExport
fun labelCount(): Int = demo.labels?.drawnCount ?: 0

/** The item whose label is at a pixel, or -1. */
@JsExport
fun labelAt(x: Double, y: Double): Int = demo.labels?.itemAt(x.toFloat(), y.toFloat()) ?: -1

/** The item whose label or symbol is at a pixel, or -1. */
@JsExport
fun itemAt(x: Double, y: Double): Int = demo.itemAt(x.toFloat(), y.toFloat(), lastDraw)

@JsExport
fun itemName(item: Int): String = demo.name(item)

/** Takes hold of the label within [radius] pixels, and returns its item or -1. */
@JsExport
fun startLabelDrag(x: Double, y: Double, radius: Double): Int =
    demo.labels?.startDrag(x.toFloat(), y.toFloat(), radius.toFloat()) ?: -1

@JsExport
fun dragLabel(x: Double, y: Double) {
    demo.labels?.dragTo(x.toFloat(), y.toFloat())
}

/** Lets go of a label. Returns true if this was a double click, which puts the label back. */
@JsExport
fun endLabelDrag(time: Double): Boolean = demo.labels?.endDrag(time.toInt()) ?: false

/** A right click for the active tool. It can end the tool, which [hasActiveTool] tells. */
@JsExport
fun secondClick(x: Double, y: Double): Boolean = demo.secondClick(x.toFloat(), y.toFloat())

/** A long press with a finger, for the active tool. */
@JsExport
fun removePoint(x: Double, y: Double) {
    demo.activeTool?.removePoint(x.toFloat(), y.toFloat())
}

@JsExport
fun hasActiveTool(): Boolean = demo.activeTool != null

/** Lets go of a label when something else begins, such as a pinch. */
@JsExport
fun cancelLabelDrag() {
    demo.labels?.endDrag()
}

@JsExport
fun isLabelMoved(item: Int): Boolean = demo.labels?.isMoved(item) ?: false

@JsExport
fun resetLabel(item: Int) {
    demo.labels?.resetPosition(item)
}

@JsExport
fun isLabelEnabled(item: Int): Boolean = demo.labels?.isEnabled(item) ?: false

@JsExport
fun setLabelEnabled(item: Int, enabled: Boolean) {
    demo.labels?.setEnabled(item, enabled)
}

@JsExport
fun labelField(item: Int, name: String): String = demo.labels?.get(item, name) ?: ""

/** Changes a field of a label, or removes it if [value] is empty. */
@JsExport
fun setLabelField(item: Int, name: String, value: String) {
    if (value.isEmpty()) demo.labels?.remove(item, name) else demo.labels?.set(item, name, value)
    if (name == ItemList.NOTE) demo.list.table.invalidate()
}

@JsExport
fun projectionName(): String = demo.projectionName

@JsExport
fun pan(deltaX: Double, deltaY: Double): Unit = demo.scene.view.pan(deltaX, deltaY)

@JsExport
fun zoom(factor: Double, x: Double, y: Double): Unit = demo.scene.view.zoom(factor, x, y)

/** Turns the grouping of nearby items on or off. */
@JsExport
fun groupItems(on: Boolean, pixelRatio: Double): Unit = demo.groupItems(on, pixelRatio.toFloat())

/** Zooms in on the group at a pixel, if there is one. */
@JsExport
fun openGroup(x: Double, y: Double): Boolean = demo.openGroup(x, y, now().toInt())

/** Number of groups on or near the screen, or -1 if items are not grouped. */
@JsExport
fun groupCount(): Int = demo.scene.clustering?.groupCount ?: -1

/** @param findsCause for the steps that leave out one part of the map at a time. */
@JsExport
fun startBenchmark(name: String, findsCause: Boolean) {
    lastReport = ""
    benchmark = Benchmark(demo, name, findsCause = findsCause)
}

/** The last benchmark report, or an empty text while one is running. */
@JsExport
fun benchmarkReport(): String = lastReport

/** The step that the benchmark is at, for people. */
@JsExport
fun benchmarkProgress(): String = benchmark?.progress.orEmpty()

/** Starts the test that runs for hours. See [LongRun]. */
@JsExport
fun startLongRun(name: String, minutes: Double) {
    longRun = LongRun(demo, name, minutes, demo.itemCount, ::timeOfDay)
}

/** True when the page has to clean up the memory, measure it and call [addLongRunReading]. */
@JsExport
fun longRunWantsReading(): Boolean = longRun?.wantsReading ?: false

/** Takes the memory in bytes and returns the report so far. */
@JsExport
fun addLongRunReading(dataBytes: Double, programBytes: Double): String {
    val run = longRun ?: return ""
    run.addReading(dataBytes, programBytes)
    return run.report()
}

@JsExport
fun longRunProgress(): String = longRun?.progress.orEmpty()

/** Frame rate and processor time since the last call, for display. */
@JsExport
fun readStats(): String {
    if (benchmark != null) return "Benchmark running"
    val stats = demo.stats
    if (stats.intervals.size < 2) return ""
    val rate = (1000 / stats.intervals.percentile(0.5)).roundToInt()
    val work = (stats.work.percentile(0.5) * 10).roundToInt() / 10.0
    stats.clear()
    return "$rate frames per second, $work ms of processor time each"
}

fun main() = Unit
