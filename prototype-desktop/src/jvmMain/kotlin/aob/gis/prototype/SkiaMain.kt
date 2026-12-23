package aob.gis.prototype

import aob.gis.map.MeshBuilder
import aob.gis.map.PixelImage
import aob.gis.map.RasterImage
import aob.gis.map.RasterLayer
import org.jetbrains.skia.BlendMode
import org.jetbrains.skia.Canvas
import org.jetbrains.skia.ColorAlphaType
import org.jetbrains.skia.ColorType
import org.jetbrains.skia.FilterTileMode
import org.jetbrains.skia.Image
import org.jetbrains.skia.ImageInfo
import org.jetbrains.skia.Paint
import org.jetbrains.skia.Rect
import org.jetbrains.skia.SamplingMode
import org.jetbrains.skia.Shader
import org.jetbrains.skia.VertexMode
import org.jetbrains.skiko.SkiaLayer
import org.jetbrains.skiko.SkikoRenderDelegate
import java.awt.event.KeyAdapter
import java.awt.event.KeyEvent
import java.awt.event.MouseAdapter
import java.awt.event.MouseEvent
import java.awt.event.MouseWheelEvent
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.WeakHashMap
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
    demo.openFile(args)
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
    private val rasterPaint = Paint()

    /** Forgets a picture as soon as the layer does. */
    private val shaders = WeakHashMap<RasterImage, Shader>()
    private val linePaint = Paint().apply { isAntiAlias = true }
    private var benchmark: Benchmark? = null
    private var lastFrame = Double.NaN
    private var lastTitle = 0.0

    override fun onRender(canvas: Canvas, width: Int, height: Int, nanoTime: Long) {
        val started = clock.millis()
        val interval = started - lastFrame
        lastFrame = started
        val density = layer.contentScale
        demo.scene.view.resize(width, height)
        demo.background.update()
        if (runBenchmark && benchmark == null) benchmark = Benchmark(demo, "Desktop Skia (${layer.renderApi})")
        val running = benchmark
        if (running != null) {
            running.frameStarted(started, interval)
        } else if (!interval.isNaN()) {
            demo.stats.intervals.add(interval)
        }
        demo.feed.advance(started)

        canvas.clear(OPAQUE or Demo.BACKGROUND)
        for (raster in demo.scene.rasters) drawRaster(canvas, raster, started.toInt())
        for (lines in demo.scene.lines) {
            linePaint.color = OPAQUE or lines.rgb
            linePaint.strokeWidth = lines.widthPixels
            canvas.drawLines(mesh.buildLines(lines), linePaint)
        }
        mesh.buildItems(started.toInt(), demo.itemSize(density))
        canvas.drawVertices(VertexMode.TRIANGLES, mesh.positions, mesh.colors, null, null, BlendMode.DST, itemPaint)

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

    private fun drawRaster(canvas: Canvas, raster: RasterLayer, now: Int) {
        rasterPaint.alpha = (raster.opacity * 255).roundToInt()
        val view = demo.scene.view
        canvas.save()
        if (view.projection.wrapsAround) {
            val world = (view.projection.bounds.width / view.metresPerPixel).toFloat()
            canvas.clipRect(Rect.makeXYWH((view.width - world) / 2, 0f, world, view.height.toFloat()))
        }
        mesh.buildRaster(raster, now) { image, positions, imagePositions ->
            rasterPaint.shader = shaders.getOrPut(image) { toShader(image as PixelImage) }
            canvas.drawVertices(
                VertexMode.TRIANGLES, positions, null, imagePositions, null, BlendMode.SRC_OVER, rasterPaint,
            )
        }
        canvas.restore()
    }

    private fun toShader(image: PixelImage): Shader {
        val bytes = ByteBuffer.allocate(image.pixels.size * 4).order(ByteOrder.LITTLE_ENDIAN)
        bytes.asIntBuffer().put(image.pixels)
        val info = ImageInfo(image.width, image.height, ColorType.RGBA_8888, ColorAlphaType.PREMUL)
        return Image.makeRaster(info, bytes.array(), image.width * 4)
            .makeShader(FilterTileMode.CLAMP, FilterTileMode.CLAMP, SamplingMode.LINEAR, null)
    }

    private fun showFrameRate(now: Double) {
        if (now - lastTitle < 1000 || demo.stats.intervals.size == 0) return
        lastTitle = now
        val rate = (1000 / demo.stats.intervals.percentile(0.5)).roundToInt()
        window.title = "AoB GIS, Skia, ${demo.describe()}, $rate fps: $HELP"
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
            if (event.keyCode == KeyEvent.VK_B) demo.nextBackground(layer.contentScale)
            val projection = event.keyCode - KeyEvent.VK_1
            if (projection in Demo.PROJECTIONS.indices) demo.changeProjection(projection)
        }
    })
}
