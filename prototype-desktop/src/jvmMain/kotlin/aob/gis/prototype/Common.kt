package aob.gis.prototype

import aob.gis.map.AwtLabelFont
import aob.gis.symbols.JavaSymbolSource
import java.awt.Font
import kotlin.math.roundToInt

internal const val WINDOW_WIDTH = 1280
internal const val WINDOW_HEIGHT = 800
internal const val HELP = "keys 1 to 4 change the projection, 0 shows the whole map, S switches symbols, L labels, G groups"

/** Creates the demo with labels and symbols. */
internal fun createDemo(width: Int, height: Int, pixelRatio: Float): Demo {
    val font = AwtLabelFont(Font(Font.SANS_SERIF, Font.PLAIN, (12 * pixelRatio).roundToInt()))
    return Demo(loadLand(), width = width, height = height, labelFont = font, pixelRatio = pixelRatio)
        .also { it.showSymbols(JavaSymbolSource()) }
}

internal fun Demo.switchSymbols(): Unit = if (showsSymbols) showArrows() else showSymbols(JavaSymbolSource())

internal fun Demo.switchLabels() {
    labels?.let { it.visible = !it.visible }
}

/** Drags the map, or the label that the drag starts on. A right click switches one label on or off. */
internal class PointerInput(private val demo: Demo) {
    private var dragging = false
    private var label = -1

    fun press(x: Double, y: Double) {
        dragging = true
        label = demo.labels?.itemAt(x.toFloat(), y.toFloat()) ?: -1
    }

    fun release() {
        dragging = false
    }

    fun move(deltaX: Double, deltaY: Double) {
        if (!dragging) return
        if (label >= 0) {
            demo.labels?.move(label, deltaX.toFloat(), deltaY.toFloat())
        } else {
            demo.scene.view.pan(deltaX, deltaY)
        }
    }

    fun rightClick(x: Double, y: Double, nowMillis: Int) {
        val labels = demo.labels ?: return
        val item = demo.itemAt(x.toFloat(), y.toFloat(), nowMillis)
        if (item >= 0) labels.setEnabled(item, !labels.isEnabled(item))
    }
}

internal fun loadLand(): ByteArray =
    checkNotNull(Demo::class.java.getResourceAsStream("/land.geojson")) { "land.geojson is missing" }
        .use { it.readBytes() }

/** Milliseconds since the program started. */
internal class Clock {
    private val start = System.nanoTime()
    fun millis(): Double = (System.nanoTime() - start) / 1e6
}
