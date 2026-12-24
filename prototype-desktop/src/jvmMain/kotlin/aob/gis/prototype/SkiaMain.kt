package aob.gis.prototype

import aob.gis.map.FillPattern
import aob.gis.map.GlobeLook
import aob.gis.map.ItemClustering
import aob.gis.map.LineDash
import aob.gis.map.MapView
import aob.gis.map.MeshBuilder
import aob.gis.map.PixelImage
import aob.gis.map.RasterImage
import aob.gis.map.RasterLayer
import aob.gis.map.ShapeLayer
import aob.gis.map.ShapePainter
import org.jetbrains.skia.BlendMode
import org.jetbrains.skia.Canvas
import org.jetbrains.skia.Color4f
import org.jetbrains.skia.ColorAlphaType
import org.jetbrains.skia.ColorFilter
import org.jetbrains.skia.ColorType
import org.jetbrains.skia.FilterMipmap
import org.jetbrains.skia.FilterMode
import org.jetbrains.skia.FilterTileMode
import org.jetbrains.skia.Font
import org.jetbrains.skia.FontMgr
import org.jetbrains.skia.FontStyle
import org.jetbrains.skia.Gradient
import org.jetbrains.skia.Image
import org.jetbrains.skia.ImageInfo
import org.jetbrains.skia.Matrix33
import org.jetbrains.skia.MipmapMode
import org.jetbrains.skia.Paint
import org.jetbrains.skia.PaintMode
import org.jetbrains.skia.PaintStrokeCap
import org.jetbrains.skia.PaintStrokeJoin
import org.jetbrains.skia.PathBuilder
import org.jetbrains.skia.PathEffect
import org.jetbrains.skia.Rect
import org.jetbrains.skia.SamplingMode
import org.jetbrains.skia.Shader
import org.jetbrains.skia.TextLine
import org.jetbrains.skia.VertexMode
import org.jetbrains.skiko.SkiaLayer
import org.jetbrains.skiko.SkiaLayerProperties
import org.jetbrains.skiko.SkikoRenderDelegate
import java.awt.BorderLayout
import java.awt.Dimension
import java.awt.event.ComponentAdapter
import java.awt.event.ComponentEvent
import java.awt.event.KeyAdapter
import java.awt.event.KeyEvent
import java.awt.event.MouseAdapter
import java.awt.event.MouseEvent
import java.awt.event.MouseWheelEvent
import java.awt.event.WindowAdapter
import java.awt.event.WindowEvent
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.WeakHashMap
import javax.swing.JFrame
import javax.swing.JPanel
import javax.swing.JPopupMenu
import javax.swing.JSplitPane
import javax.swing.SwingUtilities
import javax.swing.ToolTipManager
import javax.swing.WindowConstants
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sqrt
import kotlin.system.exitProcess

/**
 * Desktop route 2: batches through Skia, in the same window layer that Compose uses. Compose
 * itself is left out, so a Compose app would add its own cost to these numbers.
 */
fun main(args: Array<String>) = SwingUtilities.invokeLater {
    showingProblems(VERSION, args) { open(args) }
}

private const val VERSION = "Skia"

private fun open(args: Array<String>) {
    val frame = JFrame("AoB GIS, Skia: $HELP")
    val layer = SkiaLayer()
    val ratio = frame.graphicsConfiguration.defaultTransform.scaleX.toFloat()
    val demo = createDemo(WINDOW_WIDTH, WINDOW_HEIGHT, ratio)
    demo.openFile(args)
    val clock = Clock()
    if (measuresAtOnce(args)) {
        measure(demo, clock, args) { report ->
            report?.let(::println)
            exitProcess(0)
        }
        return
    }
    val map = JPanel(BorderLayout())
    map.minimumSize = Dimension(0, 0)
    layer.attachTo(map)
    // The map would cover popups that Swing draws itself.
    JPopupMenu.setDefaultLightWeightPopupEnabled(false)
    ToolTipManager.sharedInstance().isLightWeightPopupEnabled = false
    val list = ItemListPanel(demo) { clock.millis().toInt() }
    val split = JSplitPane(JSplitPane.HORIZONTAL_SPLIT, map, list).apply {
        resizeWeight = 1.0
        border = null
    }
    val divider = split.dividerSize
    list.addComponentListener(object : ComponentAdapter() {
        override fun componentShown(event: ComponentEvent) {
            split.dividerSize = divider
            split.resetToPreferredSizes()
        }

        override fun componentHidden(event: ComponentEvent) {
            split.dividerSize = 0
            split.revalidate()
        }
    })
    lateinit var painter: SkiaPainter
    val startMeasuring = {
        // One window at a time, so that the graphics card has nothing else to do.
        painter.isPaused = true
        list.isPaused = true
        frame.isVisible = false
        measure(demo, clock, args) { report ->
            frame.isVisible = true
            painter.isPaused = false
            list.isPaused = false
            layer.needRender()
            layer.requestFocusInWindow()
            if (report != null) {
                println(report)
                showReport(VERSION, report)
            }
        }
    }
    val tools = MapToolBar(demo, { layer.contentScale }, list, startMeasuring) { layer.requestFocusInWindow() }
    frame.title = "AoB GIS, Skia"
    frame.contentPane = JPanel(BorderLayout()).apply {
        add(tools, BorderLayout.NORTH)
        add(split)
    }
    painter = SkiaPainter(demo, layer, clock, tools::showStatus)
    layer.renderDelegate = painter
    listenToInput(layer, demo, clock, list, startMeasuring)
    frame.defaultCloseOperation = WindowConstants.EXIT_ON_CLOSE
    frame.setSize(WINDOW_WIDTH, WINDOW_HEIGHT)
    frame.isVisible = true
    layer.requestFocusInWindow()
}

/**
 * Measures the map alone in a window of its own, whose size and drawing don't depend on the screen.
 *
 * @param onDone gets the report, or null if the user closed the window or pressed Escape.
 */
private fun measure(demo: Demo, clock: Clock, args: Array<String>, onDone: (String?) -> Unit) {
    val frame = JFrame("AoB GIS, Skia")
    // Without waiting for the screen, the time between two frames is the time that a frame takes.
    val layer = SkiaLayer(properties = SkiaLayerProperties(isVsyncEnabled = false, isVsyncFramelimitFallbackEnabled = false))
    val map = JPanel(BorderLayout())
    map.preferredSize = Dimension(MEASURED_WIDTH, MEASURED_HEIGHT)
    layer.attachTo(map)
    val painter = SkiaPainter(demo, layer, clock) {}
    fun close(report: String?) {
        if (painter.isPaused) return
        painter.isPaused = true
        painter.benchmark?.cancel()
        // The layer is still drawing when the last frame reports.
        SwingUtilities.invokeLater {
            layer.dispose()
            frame.dispose()
            onDone(report)
        }
    }
    painter.startBenchmark = { startBenchmark(demo, VERSION, "${layer.renderApi}, ${layer.renderInfo}", args) }
    painter.onProgress = { running ->
        frame.title = "AoB GIS, Skia. ${running.progress}. Leave the window in front. Escape stops."
        running.report?.let(::close)
    }
    layer.renderDelegate = painter
    layer.addKeyListener(object : KeyAdapter() {
        override fun keyPressed(event: KeyEvent) {
            if (event.keyCode == KeyEvent.VK_ESCAPE) close(null)
        }
    })
    frame.defaultCloseOperation = WindowConstants.DO_NOTHING_ON_CLOSE
    frame.addWindowListener(object : WindowAdapter() {
        override fun windowClosing(event: WindowEvent) = close(null)
    })
    frame.contentPane = map
    frame.pack()
    frame.setLocationRelativeTo(null)
    frame.isVisible = true
    layer.requestFocusInWindow()
}

private class SkiaPainter(
    private val demo: Demo,
    private val layer: SkiaLayer,
    private val clock: Clock,
    private val showStatus: (String) -> Unit,
) : SkikoRenderDelegate {
    private val mesh = MeshBuilder(demo.scene)
    private val itemPaint = Paint()
    private val rasterPaint = Paint()

    /** Forgets a picture as soon as the layer does. */
    private val shaders = WeakHashMap<RasterImage, Shader>()
    private val linePaint = Paint().apply { isAntiAlias = true }
    private val fillPaint = Paint()
    private val skyPaint = Paint().apply { isAntiAlias = true }
    private val patternPaint = Paint()
    private val patterns = HashMap<FillPattern, Image>()
    private val strokePaint = Paint().apply {
        isAntiAlias = true
        mode = PaintMode.STROKE
        strokeCap = PaintStrokeCap.ROUND
        strokeJoin = PaintStrokeJoin.ROUND
    }
    private val groupPaint = Paint().apply { isAntiAlias = true }
    private val typeface = FontMgr.default.matchFamilyStyle(null, FontStyle.NORMAL)
    /** Set it to measure from the first frame on. By then the layer knows its graphics card. */
    var startBenchmark: (() -> Benchmark)? = null
    var benchmark: Benchmark? = null
        private set
    var onProgress: (Benchmark) -> Unit = {}
    private var lastProgress = ""

    /** Stops the drawing. Call `needRender` on the layer to go on. */
    var isPaused = false
        set(value) {
            field = value
            // Icons that another window took from the map in the meantime are missing here.
            if (!value) itemPaint.shader = null
        }
    private var lastFrame = Double.NaN
    private var lastStatus = 0.0

    override fun onRender(canvas: Canvas, width: Int, height: Int, nanoTime: Long) {
        if (isPaused) return
        val started = clock.millis()
        val interval = started - lastFrame
        lastFrame = started
        val density = layer.contentScale
        demo.scene.view.resize(width, height)
        demo.background.update()
        demo.drawing.update()
        demo.terrain.update()
        if (benchmark == null) benchmark = startBenchmark?.invoke()
        val running = benchmark
        if (running != null) {
            running.frameStarted(started, interval)
        } else if (!interval.isNaN()) {
            demo.stats.intervals.add(interval)
        }
        demo.feed.advance(started, SimulatedFeed.LONGEST_MILLIS)

        demo.scene.advanceGlobe(started.toInt())
        canvas.clear(OPAQUE or Demo.BACKGROUND)
        if (demo.scene.view.isGlobe) drawSpace(canvas)
        for (raster in demo.scene.rasters) drawRaster(canvas, raster, started.toInt())
        for (lines in demo.scene.lines) {
            linePaint.color = OPAQUE or lines.rgb
            linePaint.strokeWidth = lines.widthPixels
            canvas.drawLines(mesh.buildLines(lines), linePaint)
        }
        if (demo.scene.view.isGlobe) drawEdge(canvas)
        val now = started.toInt()
        for (shapes in demo.scene.shapes) if (!shapes.aboveItems) drawShapes(canvas, shapes)
        if (mesh.buildHeadings(now, demo.itemSize(density), demo.iconScale()) > 0) drawMesh(canvas)
        mesh.buildItems(now, demo.itemSize(density), demo.iconScale())
        drawMesh(canvas)
        demo.scene.clustering?.let { drawGroups(canvas, it, now) }
        if (mesh.buildLabels(now, demo.itemSize(density), demo.iconScale()) > 0) drawMesh(canvas)
        for (shapes in demo.scene.shapes) if (shapes.aboveItems) drawShapes(canvas, shapes)
        if (mesh.buildHighlights(now, demo.iconScale()) > 0) drawMesh(canvas)

        val work = clock.millis() - started
        if (running != null) {
            running.frameFinished(work)
            if (running.report != null || running.progress != lastProgress) {
                lastProgress = running.progress
                onProgress(running)
            }
        } else {
            demo.stats.work.add(work)
            showFrameRate(started)
        }
        layer.needRender()
    }

    /** The empty globe and the space around it, in the colours that the OpenGL and WebGL renderers use. */
    private fun drawSpace(canvas: Canvas) {
        val view = demo.scene.view
        val bend = view.globeBend
        val radius = view.globeRadius.toFloat()
        if (isFarFromEdge(view)) return
        val x = view.width / 2f
        val y = view.height / 2f
        skyPaint.mode = PaintMode.FILL
        skyPaint.color = withOpacity(scaled(Demo.BACKGROUND, GlobeLook.SPACE), bend * bend)
        canvas.drawPaint(skyPaint)
        // Six widths out, nothing is left of the glow.
        val reach = 1 + 6 * GlobeLook.GLOW_WIDTH
        val steps = 0..12
        val glow = steps.map { Color4f(withOpacity(GlobeLook.GLOW_RGB, bend * bend * exp(-it / 2.0))) }
        val glowPlaces = steps.map { (1 + it / 2f * GlobeLook.GLOW_WIDTH) / reach }.toFloatArray()
        Shader.makeRadialGradient(x, y, radius * reach, Gradient(Gradient.Colors(glow.toTypedArray(), glowPlaces, FilterTileMode.CLAMP))).use {
            skyPaint.color = OPAQUE
            skyPaint.shader = it
            canvas.drawCircle(x, y, radius * reach, skyPaint)
            skyPaint.shader = null
        }
        skyPaint.color = OPAQUE or scaled(Demo.BACKGROUND, GlobeLook.SEA)
        skyPaint.alpha = (255 * bend * bend).roundToInt()
        canvas.drawCircle(x, y, radius, skyPaint)
    }

    /** The shade towards the edge of the globe, and the thin line around it. */
    private fun drawEdge(canvas: Canvas) {
        val view = demo.scene.view
        val strength = (view.globeBend * 20 - 19).coerceAtLeast(0.0)
        if (strength == 0.0 || isFarFromEdge(view)) return
        val radius = view.globeRadius.toFloat()
        val x = view.width / 2f
        val y = view.height / 2f
        val places = FloatArray(17) { sqrt(it / 16f) }
        val colors = Array(17) { Color4f(withOpacity(0, strength * GlobeLook.SHADE * (1 - sqrt(1 - it / 16.0)).pow(2))) }
        Shader.makeRadialGradient(x, y, radius, Gradient(Gradient.Colors(colors, places, FilterTileMode.CLAMP))).use {
            skyPaint.mode = PaintMode.FILL
            skyPaint.color = OPAQUE
            skyPaint.shader = it
            canvas.drawCircle(x, y, radius, skyPaint)
            skyPaint.shader = null
        }
        skyPaint.mode = PaintMode.STROKE
        skyPaint.strokeWidth = 2f
        skyPaint.color = withOpacity(GlobeLook.EDGE_RGB, strength)
        canvas.drawCircle(x, y, radius, skyPaint)
    }

    private fun isFarFromEdge(view: MapView) =
        view.globeBend == 1.0 && view.globeRadius > 2 * hypot(view.width / 2.0, view.height / 2.0)

    private fun scaled(rgb: Int, by: Float) =
        intArrayOf(16, 8, 0).fold(0) { sum, shift -> sum or (((rgb shr shift and 0xFF) * by).roundToInt() shl shift) }

    private fun withOpacity(rgb: Int, opacity: Double) = ((opacity * 255).roundToInt() shl 24) or rgb

    private fun drawRaster(canvas: Canvas, raster: RasterLayer, now: Int) {
        rasterPaint.alpha = (raster.opacity * 255).roundToInt()
        val view = demo.scene.view
        canvas.save()
        if (view.projection.wrapsAround && !view.isGlobe) {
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

    private fun drawShapes(canvas: Canvas, layer: ShapeLayer) {
        val view = demo.scene.view
        val scale = layer.pixelScale
        canvas.save()
        if (view.projection.wrapsAround && !view.isGlobe) {
            val world = (view.projection.bounds.width / view.metresPerPixel).toFloat()
            canvas.clipRect(Rect.makeXYWH((view.width - world) / 2, 0f, world, view.height.toFloat()))
        }
        val (patternX, patternY) = mesh.patternOffset(scale)
        mesh.buildShapes(layer, object : ShapePainter {
            override fun fill(triangles: FloatArray, argb: Int, pattern: FillPattern) {
                fillPaint.color = argb
                if (pattern == FillPattern.SOLID) {
                    canvas.drawVertices(VertexMode.TRIANGLES, triangles, null, null, null, BlendMode.SRC_OVER, fillPaint)
                    return
                }
                val tile = patterns.getOrPut(pattern) { toImage(mesh.buildPattern(pattern, scale)) }
                tile.makeShader(FilterTileMode.REPEAT, FilterTileMode.REPEAT, SamplingMode.DEFAULT, Matrix33.makeTranslate(patternX, patternY)).use {
                    patternPaint.shader = it
                    patternPaint.alpha = argb ushr 24
                    patternPaint.colorFilter = ColorFilter.makeBlend(argb or OPAQUE, BlendMode.SRC_IN)
                    canvas.drawVertices(VertexMode.TRIANGLES, triangles, null, triangles, null, BlendMode.SRC_OVER, patternPaint)
                    patternPaint.shader = null
                }
            }

            override fun line(points: FloatArray, argb: Int, width: Float, dash: LineDash) {
                strokePaint.color = argb
                strokePaint.strokeWidth = width
                strokePaint.pathEffect = when (dash) {
                    LineDash.SOLID -> null
                    LineDash.DASHED -> PathEffect.makeDash(floatArrayOf(3 * width, 3 * width), 0f)
                    LineDash.DOTTED -> PathEffect.makeDash(floatArrayOf(0.01f, 2.5f * width), 0f)
                    LineDash.DASH_DOT -> PathEffect.makeDash(floatArrayOf(3 * width, 3 * width, 0.01f, 3 * width), 0f)
                }
                PathBuilder().use { path ->
                    path.moveTo(points[0], points[1])
                    for (i in 2 until points.size step 2) path.lineTo(points[i], points[i + 1])
                    // A point is a line without a length, which only has its round ends.
                    if (points.size == 4 && points[0] == points[2] && points[1] == points[3]) path.lineTo(points[0] + 0.01f, points[1])
                    path.detach().use { canvas.drawPath(it, strokePaint) }
                }
            }
        })
        canvas.restore()
        if (mesh.buildShapeTexts(layer) > 0) drawMesh(canvas)
    }

    private fun toImage(image: PixelImage): Image {
        val bytes = ByteBuffer.allocate(image.pixels.size * 4).order(ByteOrder.LITTLE_ENDIAN)
        bytes.asIntBuffer().put(image.pixels)
        return Image.makeRaster(ImageInfo(image.width, image.height, ColorType.RGBA_8888, ColorAlphaType.PREMUL), bytes.array(), image.width * 4)
    }

    private fun toShader(image: PixelImage): Shader {
        return toImage(image)
            .makeShader(FilterTileMode.CLAMP, FilterTileMode.CLAMP, SamplingMode.LINEAR, null)
    }

    /** Multiplies the colours of the corners with the icons. */
    private fun drawMesh(canvas: Canvas) {
        if (mesh.takeIconChange() || itemPaint.shader == null) {
            val pixels = mesh.iconPixels
            val bytes = ByteBuffer.allocate(pixels.size * Int.SIZE_BYTES).order(ByteOrder.LITTLE_ENDIAN)
            bytes.asIntBuffer().put(pixels)
            val info = ImageInfo(mesh.iconWidth, pixels.size / mesh.iconWidth, ColorType.RGBA_8888, ColorAlphaType.PREMUL)
            itemPaint.shader = Image.makeRaster(info, bytes.array(), info.minRowBytes).makeShader(
                FilterTileMode.CLAMP, FilterTileMode.CLAMP, FilterMipmap(FilterMode.LINEAR, MipmapMode.LINEAR), null,
            )
        }
        canvas.drawVertices(
            VertexMode.TRIANGLES, mesh.positions, mesh.colors, mesh.iconPlaces, null, BlendMode.MODULATE, itemPaint,
        )
    }

    private fun drawGroups(canvas: Canvas, clustering: ItemClustering, now: Int) {
        for (group in 0 until clustering.groupCount) {
            val x = clustering.screenX(group, now).toFloat()
            // On the far side of the globe.
            if (x.isNaN()) continue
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
        if (now - lastStatus < 1000 || demo.stats.intervals.size == 0) return
        lastStatus = now
        val rate = (1000 / demo.stats.intervals.percentile(0.5)).roundToInt()
        showStatus("${demo.describe()}, $rate fps")
        demo.stats.clear()
    }

    private companion object {
        const val OPAQUE = 0xFF shl 24
    }
}

private val DRAWING_KEYS = mapOf(
    KeyEvent.VK_D to DrawingKey.NEXT_TOOL, KeyEvent.VK_ENTER to DrawingKey.FINISH, KeyEvent.VK_ESCAPE to DrawingKey.CANCEL,
    KeyEvent.VK_DELETE to DrawingKey.REMOVE, KeyEvent.VK_BACK_SPACE to DrawingKey.REMOVE, KeyEvent.VK_Z to DrawingKey.UNDO,
    KeyEvent.VK_Y to DrawingKey.REDO, KeyEvent.VK_X to DrawingKey.EXAMPLES,
)

private fun listenToInput(layer: SkiaLayer, demo: Demo, clock: Clock, list: ItemListPanel, startMeasuring: () -> Unit) {
    val view = demo.scene.view
    val pointer = PointerInput(demo)
    val mouse = object : MouseAdapter() {
        private var lastX = 0
        private var lastY = 0

        override fun mousePressed(event: MouseEvent) {
            // Takes the keyboard back from the list.
            layer.requestFocusInWindow()
            lastX = event.x
            lastY = event.y
            val scale = layer.contentScale.toDouble()
            if (SwingUtilities.isLeftMouseButton(event)) {
                pointer.press(event.x * scale, event.y * scale)
            } else {
                pointer.rightClick(event.x * scale, event.y * scale, clock.millis().toInt())
            }
        }

        override fun mouseClicked(event: MouseEvent) {
            if (!SwingUtilities.isLeftMouseButton(event)) return
            val scale = layer.contentScale
            val item = demo.itemAt(event.x * scale, event.y * scale, clock.millis().toInt())
            if (item >= 0) list.pick(item, event)
        }

        override fun mouseReleased(event: MouseEvent) = pointer.release()

        override fun mouseDragged(event: MouseEvent) {
            val scale = layer.contentScale.toDouble()
            pointer.move((event.x - lastX) * scale, (event.y - lastY) * scale)
            lastX = event.x
            lastY = event.y
        }

        override fun mouseMoved(event: MouseEvent) {
            val scale = layer.contentScale.toDouble()
            pointer.hover(event.x * scale, event.y * scale)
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
        override fun keyTyped(event: KeyEvent) = demo.debugKey(event.keyChar)

        override fun keyPressed(event: KeyEvent) {
            if (event.keyCode == KeyEvent.VK_M) startMeasuring()
            if (event.keyCode == KeyEvent.VK_0) view.showAll()
            if (event.keyCode == KeyEvent.VK_W) demo.showsGlobe = !demo.showsGlobe
            if (event.keyCode == KeyEvent.VK_B) demo.nextBackground(layer.contentScale)
            if (event.keyCode == KeyEvent.VK_T) demo.nextTerrain()
            if (event.keyCode == KeyEvent.VK_S) demo.switchSymbols()
            if (event.keyCode == KeyEvent.VK_H) demo.showsHeadings = !demo.showsHeadings
            if (event.keyCode == KeyEvent.VK_L) demo.switchLabels()
            DRAWING_KEYS[event.keyCode]?.let(demo::drawingKey)
            if (event.keyCode == KeyEvent.VK_G) demo.groupItems(demo.scene.clustering == null, layer.contentScale)
            val projection = event.keyCode - KeyEvent.VK_1
            if (projection in Demo.PROJECTIONS.indices) demo.changeProjection(projection)
        }
    })
}
