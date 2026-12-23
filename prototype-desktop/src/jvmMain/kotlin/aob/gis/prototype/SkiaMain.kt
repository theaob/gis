package aob.gis.prototype

import aob.gis.map.ItemClustering
import aob.gis.map.MeshBuilder
import org.jetbrains.skia.BlendMode
import org.jetbrains.skia.Canvas
import org.jetbrains.skia.Font
import org.jetbrains.skia.FontMgr
import org.jetbrains.skia.FontStyle
import org.jetbrains.skia.Paint
import org.jetbrains.skia.TextLine
import org.jetbrains.skia.VertexMode
import org.jetbrains.skiko.SkiaLayer
import org.jetbrains.skiko.SkikoRenderDelegate
import java.awt.event.KeyAdapter
import java.awt.event.KeyEvent
import java.awt.event.MouseAdapter
import java.awt.event.MouseEvent
import java.awt.event.MouseWheelEvent
import javax.swing.JFrame
import javax.swing.SwingUtilities
import javax.swing.WindowConstants
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.system.exitProcess

/**
 * Desktop route 2: batches through Skia, in the same window layer that Compose uses. Compose
 * itself is left out, so a Compose app would add its own cost to these numbers.
 */
fun main(args: Array<String>) = SwingUtilities.invokeLater {
    val demo = Demo(loadLand(), width = WINDOW_WIDTH, height = WINDOW_HEIGHT)
    val frame = JFrame("AoB GIS, Skia: $HELP")
    val layer = SkiaLayer()
    layer.renderDelegate = SkiaPainter(demo, layer, frame, "--benchmark" in args)
    layer.attachTo(frame.contentPane)
    listenToInput(layer, demo)
    frame.defaultCloseOperation = WindowConstants.EXIT_ON_CLOSE
    frame.setSize(WINDOW_WIDTH, WINDOW_HEIGHT)
    frame.isVisible = true
    layer.requestFocusInWindow()
}

private class SkiaPainter(
    private val demo: Demo,
    private val layer: SkiaLayer,
    private val window: JFrame,
    private val runBenchmark: Boolean,
) : SkikoRenderDelegate {
    private val mesh = MeshBuilder(demo.scene)
    private val clock = Clock()
    private val itemPaint = Paint()
    private val linePaint = Paint().apply { isAntiAlias = true }
    private val groupPaint = Paint().apply { isAntiAlias = true }
    private val typeface = FontMgr.default.matchFamilyStyle(null, FontStyle.NORMAL)
    private var benchmark: Benchmark? = null
    private var lastFrame = Double.NaN
    private var lastTitle = 0.0

    override fun onRender(canvas: Canvas, width: Int, height: Int, nanoTime: Long) {
        val started = clock.millis()
        val interval = started - lastFrame
        lastFrame = started
        val density = layer.contentScale
        demo.scene.view.resize(width, height)
        if (runBenchmark && benchmark == null) benchmark = Benchmark(demo, "Desktop Skia (${layer.renderApi})")
        val running = benchmark
        if (running != null) {
            running.frameStarted(started, interval)
        } else if (!interval.isNaN()) {
            demo.stats.intervals.add(interval)
        }
        demo.feed.advance(started)

        canvas.clear(OPAQUE or Demo.BACKGROUND)
        for (lines in demo.scene.lines) {
            linePaint.color = OPAQUE or lines.rgb
            linePaint.strokeWidth = lines.widthPixels
            canvas.drawLines(mesh.buildLines(lines), linePaint)
        }
        mesh.buildItems(started.toInt(), demo.itemSize(density))
        canvas.drawVertices(VertexMode.TRIANGLES, mesh.positions, mesh.colors, null, null, BlendMode.DST, itemPaint)
        demo.scene.clustering?.let { drawGroups(canvas, it, started.toInt()) }

        val work = clock.millis() - started
        if (running != null) {
            running.frameFinished(work)
            running.report?.let {
                println(it)
                exitProcess(0)
            }
        } else {
            demo.stats.work.add(work)
            showFrameRate(started)
        }
        layer.needRender()
    }

    private fun drawGroups(canvas: Canvas, clustering: ItemClustering, now: Int) {
        for (group in 0 until clustering.groupCount) {
            val x = clustering.screenX(group, now).toFloat()
            val y = clustering.screenY(group, now).toFloat()
            val radius = clustering.radiusPixels(group)
            val items = clustering.itemCount(group)
            var angle = -90f
            clustering.forEachColor(group) { rgb, count ->
                val sweep = 360f * count / items
                groupPaint.color = OPAQUE or rgb
                canvas.drawArc(x - radius, y - radius, x + radius, y + radius, angle, sweep, true, groupPaint)
                angle += sweep
            }
            groupPaint.color = OPAQUE or Demo.BACKGROUND
            canvas.drawCircle(x, y, radius * 0.8f, groupPaint)
            groupPaint.color = OPAQUE or 0xFFFFFF
            val label = clustering.label(group)
            // Longer numbers get smaller digits, so that they fit inside the ring.
            val font = Font(typeface, radius * minOf(0.8f, 2.2f / label.length))
            val line = TextLine.make(label, font)
            canvas.drawTextLine(line, x - line.width / 2, y + line.capHeight / 2, groupPaint)
            line.close()
            font.close()
        }
    }

    private fun showFrameRate(now: Double) {
        if (now - lastTitle < 1000 || demo.stats.intervals.size == 0) return
        lastTitle = now
        val rate = (1000 / demo.stats.intervals.percentile(0.5)).roundToInt()
        window.title = "AoB GIS, Skia, ${demo.scene.view.projection.name}, $rate fps: $HELP"
        demo.stats.clear()
    }

    private companion object {
        const val OPAQUE = 0xFF shl 24
    }
}

private fun listenToInput(layer: SkiaLayer, demo: Demo) {
    val view = demo.scene.view
    val mouse = object : MouseAdapter() {
        private var lastX = 0
        private var lastY = 0

        override fun mousePressed(event: MouseEvent) {
            lastX = event.x
            lastY = event.y
        }

        override fun mouseDragged(event: MouseEvent) {
            val scale = layer.contentScale.toDouble()
            view.pan((event.x - lastX) * scale, (event.y - lastY) * scale)
            mousePressed(event)
        }

        override fun mouseWheelMoved(event: MouseWheelEvent) {
            val scale = layer.contentScale.toDouble()
            view.zoom(1.2.pow(-event.preciseWheelRotation), event.x * scale, event.y * scale)
        }
    }
    layer.addMouseListener(mouse)
    layer.addMouseMotionListener(mouse)
    layer.addMouseWheelListener(mouse)
    layer.addKeyListener(object : KeyAdapter() {
        override fun keyPressed(event: KeyEvent) {
            if (event.keyCode == KeyEvent.VK_0) view.showAll()
            if (event.keyCode == KeyEvent.VK_G) demo.groupItems(demo.scene.clustering == null, layer.contentScale)
            val projection = event.keyCode - KeyEvent.VK_1
            if (projection in Demo.PROJECTIONS.indices) demo.changeProjection(projection)
        }
    })
}
