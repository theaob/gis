@file:OptIn(kotlin.js.ExperimentalWasmJsInterop::class, kotlin.js.ExperimentalJsExport::class)

package aob.gis.prototype

import aob.gis.map.MapRenderer
import aob.gis.map.WebGlDevice
import kotlin.math.roundToInt

/*
 * The functions that index.html calls. The page owns the buttons, the pointer and the frame loop,
 * and everything on the map is drawn from here.
 */

private lateinit var demo: Demo
private lateinit var renderer: MapRenderer
private var benchmark: Benchmark? = null
private var lastReport = ""
private var lastFrame = Double.NaN

private fun now(): Double = js("performance.now()")

/** @param gl a `WebGL2RenderingContext`. */
@JsExport
fun start(gl: JsAny, landGeoJson: String, itemCount: Int, width: Int, height: Int) {
    demo = Demo(landGeoJson.encodeToByteArray(), itemCount, width, height)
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
    if (running != null) running.frameStarted(started, interval) else demo.stats.intervals.add(interval)
    demo.feed.advance(started)
    renderer.draw(started.toInt(), demo.itemSize(pixelRatio.toFloat()))
    val work = now() - started
    if (running != null) running.frameFinished(work) else demo.stats.work.add(work)
    running?.report?.let {
        lastReport = it
        benchmark = null
    }
}

@JsExport
fun changeProjection(index: Int): Unit = demo.changeProjection(index)

@JsExport
fun projectionName(): String = demo.scene.view.projection.name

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

@JsExport
fun startBenchmark(name: String) {
    lastReport = ""
    benchmark = Benchmark(demo, name)
}

/** The last benchmark report, or an empty text while one is running. */
@JsExport
fun benchmarkReport(): String = lastReport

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
