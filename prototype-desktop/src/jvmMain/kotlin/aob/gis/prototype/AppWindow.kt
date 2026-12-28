package aob.gis.prototype

import aob.gis.map.MapRenderer
import aob.gis.table.PickMode
import org.lwjgl.opengl.GL
import org.lwjgl.opengl.GL33C.GL_RENDERER
import org.lwjgl.opengl.GL33C.GL_VERSION
import org.lwjgl.opengl.GL33C.glGetString
import org.lwjgl.opengl.awt.AWTGLCanvas
import org.lwjgl.opengl.awt.GLData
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
import javax.imageio.ImageIO
import javax.swing.JFrame
import javax.swing.JPanel
import javax.swing.JPopupMenu
import javax.swing.JSplitPane
import javax.swing.SwingUtilities
import javax.swing.ToolTipManager
import javax.swing.WindowConstants
import java.util.concurrent.locks.LockSupport
import kotlin.concurrent.thread
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.system.exitProcess

/** The map with its toolbar and the item list, in a Swing window. */
internal fun openAppWindow(args: Array<String>) = SwingUtilities.invokeLater {
    showingProblems(args) { open(args) }
}

private fun open(args: Array<String>) {
    val frame = JFrame("The AoB's GIS")
    frame.iconImages = windowIcons()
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
    val longTest = LongTest.from(args)
    if (longTest?.runsHere == false) return
    // The map would cover popups that Swing draws itself.
    JPopupMenu.setDefaultLightWeightPopupEnabled(false)
    ToolTipManager.sharedInstance().isLightWeightPopupEnabled = false
    val map = MapCanvas(demo, clock, args, waitsForScreen = true)
    map.longTest = longTest
    map.showProgress = { frame.title = "The AoB's GIS. $it. Leave the windows open, and don't minimize them." }
    val list = ItemListPanel(demo) { clock.millis().toInt() }
    val debug = DebugPanel(demo) { map.requestFocusInWindow() }
    val layers = LayerPanel(demo.layers) { map.requestFocusInWindow() }
    val tactical = TacticalPanel(demo) { map.requestFocusInWindow() }
    val features = FeaturePanel(demo.services) { map.requestFocusInWindow() }
    val coordinates = CoordinatesPanel(demo.coordinates) { map.requestFocusInWindow() }
    val charts = ChartPanel(demo.charts) { map.requestFocusInWindow() }
    val mapSide = JPanel(BorderLayout()).apply {
        minimumSize = Dimension(0, 0)
        add(JPanel(BorderLayout()).apply {
            add(JPanel(BorderLayout()).apply {
                add(layers, BorderLayout.WEST)
                add(tactical, BorderLayout.EAST)
            }, BorderLayout.WEST)
            add(JPanel(BorderLayout()).apply {
                add(features, BorderLayout.WEST)
                add(charts, BorderLayout.EAST)
            })
            add(JPanel(BorderLayout()).apply {
                add(coordinates, BorderLayout.WEST)
                add(debug, BorderLayout.EAST)
            }, BorderLayout.EAST)
        }, BorderLayout.WEST)
        add(map)
        add(ProfilePanel(demo.sighting), BorderLayout.SOUTH)
    }
    val split = JSplitPane(JSplitPane.HORIZONTAL_SPLIT, mapSide, list).apply {
        resizeWeight = 1.0
        border = null
    }
    val divider = split.dividerSize
    // The list comes back as wide as it was.
    var listWidth = list.preferredSize.width
    list.addComponentListener(object : ComponentAdapter() {
        override fun componentShown(event: ComponentEvent) {
            split.dividerSize = divider
            split.dividerLocation = split.width - divider - listWidth
        }

        override fun componentResized(event: ComponentEvent) {
            if (list.isVisible && list.width > 0) listWidth = list.width
        }

        override fun componentHidden(event: ComponentEvent) {
            split.dividerSize = 0
            split.revalidate()
        }
    })
    // Closed at the start, so that the map has all the room. The long test tests the list too.
    if (longTest == null) {
        list.isVisible = false
        split.dividerSize = 0
    }
    val startMeasuring = start@{
        if (longTest != null) return@start
        // One window at a time, so that the graphics card has nothing else to do.
        map.stop()
        list.isPaused = true
        frame.isVisible = false
        measure(demo, clock, args) { report ->
            frame.isVisible = true
            list.isPaused = false
            map.start()
            map.requestFocusInWindow()
            if (report != null) {
                println(report)
                showReport("OpenGL", report)
            }
        }
    }
    val tools = MapToolBar(demo, { map.pixelRatio }, list, debug, layers, features, charts, coordinates, startMeasuring) { map.requestFocusInWindow() }
    map.showStatus = tools::showStatus
    map.showSpeed = debug::update
    map.afterFrame = list::continueRefresh
    frame.contentPane = JPanel(BorderLayout()).apply {
        add(tools, BorderLayout.NORTH)
        add(split)
    }
    listenToInput(map, demo, clock, list, features, charts, coordinates, startMeasuring)
    frame.defaultCloseOperation = WindowConstants.EXIT_ON_CLOSE
    frame.setSize(WINDOW_WIDTH, WINDOW_HEIGHT)
    if ("--maximized" in args) frame.extendedState = JFrame.MAXIMIZED_BOTH
    frame.isVisible = true
    map.start()
    map.requestFocusInWindow()
}

/** The logo in the sizes that Windows and Linux show it in. `tools/app_icons.py` makes them. */
private fun windowIcons() = listOf(16, 24, 32, 48, 64, 128, 256).map { size ->
    loadResource("/icons/$size.png").inputStream().use { ImageIO.read(it) }
}

/**
 * Measures the map alone in a window of its own, whose size and drawing don't depend on the screen.
 *
 * @param onDone gets the report, or null if the user closed the window or pressed Escape.
 */
private fun measure(demo: Demo, clock: Clock, args: Array<String>, onDone: (String?) -> Unit) {
    val frame = JFrame("The AoB's GIS")
    frame.iconImages = windowIcons()
    // Without waiting for the screen, the time between two frames is the time that a frame takes.
    val map = MapCanvas(demo, clock, args, waitsForScreen = false)
    map.preferredSize = Dimension(MEASURED_WIDTH, MEASURED_HEIGHT)
    var isClosed = false
    fun close(report: String?) {
        if (isClosed) return
        isClosed = true
        map.stop()
        map.benchmark?.cancel()
        frame.dispose()
        onDone(report)
    }
    map.isMeasuring = true
    var lastProgress = ""
    map.onProgress = { running ->
        // Only at the start of a step, because a new title takes time from the frame.
        if (running.progress != lastProgress) {
            lastProgress = running.progress
            frame.title = "The AoB's GIS. $lastProgress. Leave the window in front. Escape stops."
        }
        // The map is still drawing when the last frame reports.
        running.report?.let { report -> SwingUtilities.invokeLater { close(report) } }
    }
    map.addKeyListener(object : KeyAdapter() {
        override fun keyPressed(event: KeyEvent) {
            if (event.keyCode == KeyEvent.VK_ESCAPE) close(null)
        }
    })
    frame.defaultCloseOperation = WindowConstants.DO_NOTHING_ON_CLOSE
    frame.addWindowListener(object : WindowAdapter() {
        override fun windowClosing(event: WindowEvent) = close(null)
    })
    frame.contentPane = JPanel(BorderLayout()).apply { add(map) }
    frame.pack()
    frame.setLocationRelativeTo(null)
    frame.isVisible = true
    map.start()
    map.requestFocusInWindow()
}

/** Draws the map with OpenGL inside a Swing window, on the thread of Swing, like all changes to the map. */
private class MapCanvas(
    private val demo: Demo,
    private val clock: Clock,
    private val args: Array<String>,
    private val waitsForScreen: Boolean,
) : AWTGLCanvas(
    GLData().apply {
        majorVersion = 3
        minorVersion = 3
        profile = GLData.Profile.CORE
        forwardCompatible = true
        samples = SAMPLES
        swapInterval = if (waitsForScreen) 1 else 0
    },
) {
    val pixelRatio: Float get() = graphicsConfiguration?.defaultTransform?.scaleX?.toFloat() ?: 1f

    /** Set it to measure from the first frame on. By then the canvas knows its graphics card. */
    var isMeasuring = false
    var benchmark: Benchmark? = null
        private set
    var onProgress: (Benchmark) -> Unit = {}
    var longTest: LongTest? = null
    var showProgress: (String) -> Unit = {}
    var showStatus: (String) -> Unit = {}

    /** Gets the frames per second and the median processor time of a frame, once per second. */
    var showSpeed: (Int, Double) -> Unit = { _, _ -> }

    /** Small pieces of other work, which must not hold up the map. */
    var afterFrame: () -> Unit = {}

    private var renderer: MapRenderer? = null
    private var lastFrame = Double.NaN
    private var lastStatus = 0.0

    /** Belongs to the running loop, if there is one. Another start gets a new one. */
    private var loop: Any? = null

    init {
        minimumSize = Dimension(0, 0)
    }

    fun start() {
        val own = Any()
        loop = own
        lastFrame = Double.NaN
        thread(isDaemon = true, name = "Map frames") {
            var goesOn = true
            val pace = FramePace()
            while (goesOn) {
                var isDrawn = false
                val started = System.nanoTime()
                // One at a time, so that Swing can handle its own events between two frames.
                SwingUtilities.invokeAndWait {
                    goesOn = loop === own
                    if (goesOn) isDrawn = drawFrame()
                }
                if (goesOn && isDrawn && waitsForScreen) pace.frameDrawn(started, framePeriod())
                // A hidden window has no screen to wait for.
                if (goesOn && !isDrawn) Thread.sleep(HIDDEN_MILLIS)
            }
        }
    }

    /** Nanoseconds between two pictures of the screen. */
    private fun framePeriod(): Long {
        val rate = graphicsConfiguration?.device?.displayMode?.refreshRate ?: 0
        return 1_000_000_000L / if (rate > 0) rate else 60
    }

    /** Also gives back what the map has on the graphics card, because another window may draw it next. */
    fun stop() {
        loop = null
        disposeCanvas()
        renderer = null
    }

    private fun drawFrame(): Boolean {
        val window = SwingUtilities.getWindowAncestor(this) as? JFrame
        if (!isShowing || width == 0 || height == 0 || window == null || window.extendedState and JFrame.ICONIFIED != 0) return false
        try {
            openAndRender()
        } catch (problem: Throwable) {
            // Without this, the same problem would come back with every frame.
            loop = null
            showingProblems(args) { throw problem }
        }
        return true
    }

    private fun openAndRender() {
        while (true) {
            try {
                return render()
            } catch (problem: RuntimeException) {
                // Some graphics cards can't smooth edges this way, and some can't wait for the screen.
                when {
                    renderer != null -> throw problem
                    data.swapInterval != null -> data.swapInterval = null
                    data.samples > 0 -> data.samples = 0
                    else -> throw problem
                }
                disposeCanvas()
            }
        }
    }

    override fun initGL() {
        GL.createCapabilities()
        renderer = MapRenderer(OpenGlDevice(steadyMemory = "--unsteady-memory" !in args), demo.scene, Demo.BACKGROUND)
        if (isMeasuring && benchmark == null) {
            benchmark = startBenchmark(demo, "OpenGL", describeCard(), args)
        }
    }

    private fun describeCard() = "${glGetString(GL_RENDERER)}, OpenGL ${glGetString(GL_VERSION)}"

    override fun paintGL() {
        val started = clock.millis()
        val interval = started - lastFrame
        lastFrame = started
        demo.scene.view.resize(framebufferWidth, framebufferHeight)
        demo.background.update()
        demo.tools.forEach(MapTool::update)
        demo.terrain.update(started.toInt())
        demo.services.update(started.toInt())
        demo.charts.update(started.toInt())
        val running = benchmark
        if (running != null) {
            running.frameStarted(started, interval)
        } else if (!interval.isNaN()) {
            demo.stats.intervals.add(interval)
        }
        val updated = clock.millis()
        longTest?.frameStarted(demo, ::describeCard, interval, showProgress)
        longTest?.spent(LongRun.Part.UPDATE, updated - started)
        val fed = clock.millis()
        demo.feed.advance(started, SimulatedFeed.LONGEST_MILLIS)
        demo.nowMillis = started.toInt()
        val drawn = clock.millis()
        longTest?.spent(LongRun.Part.FEED, drawn - fed)
        checkNotNull(renderer).draw(started.toInt(), demo.itemSize(pixelRatio), demo.iconScale())
        val finished = clock.millis()
        longTest?.spent(LongRun.Part.DRAW, finished - drawn)
        val work = finished - started
        if (running != null) running.frameFinished(work) else demo.stats.work.add(work)
        swapBuffers()
        longTest?.spent(LongRun.Part.SHOW, clock.millis() - finished)
        if (running != null) {
            onProgress(running)
        } else if (started - lastStatus > 1000 && demo.stats.intervals.size > 0) {
            lastStatus = started
            val rate = (1000 / demo.stats.intervals.percentile(0.5)).roundToInt()
            showStatus("${demo.describe()}, $rate fps")
            showSpeed(rate, demo.stats.work.percentile(0.5))
            demo.stats.clear()
        }
        val listed = clock.millis()
        afterFrame()
        longTest?.spent(LongRun.Part.LIST, clock.millis() - listed)
    }

    private companion object {
        const val SAMPLES = 4
        const val HIDDEN_MILLIS = 50L
    }
}

/**
 * Keeps the map from drawing more often than the screen shows. Usually the graphics driver does that,
 * but not for a covered window on a Mac, and not at all with some drivers.
 */
private class FramePace {
    private var quickFrames = 0
    private var pacedFrames = 0

    /** Call it after each frame, with the time when it started. */
    fun frameDrawn(started: Long, period: Long) {
        if (pacedFrames > 0) {
            pacedFrames--
            LockSupport.parkNanos(started + period - System.nanoTime())
            return
        }
        quickFrames = if (System.nanoTime() - started < period / 2) quickFrames + 1 else 0
        if (quickFrames == QUICK_FRAMES) {
            quickFrames = 0
            // After that, the driver gets another chance.
            pacedFrames = PACED_FRAMES
        }
    }

    private companion object {
        const val QUICK_FRAMES = 20
        const val PACED_FRAMES = 1000
    }
}

private val TOOL_KEYS = mapOf(
    KeyEvent.VK_ENTER to ToolKey.FINISH, KeyEvent.VK_ESCAPE to ToolKey.CANCEL, KeyEvent.VK_DELETE to ToolKey.REMOVE,
    KeyEvent.VK_BACK_SPACE to ToolKey.REMOVE, KeyEvent.VK_Z to ToolKey.UNDO, KeyEvent.VK_Y to ToolKey.REDO,
)

private fun listenToInput(
    map: MapCanvas, demo: Demo, clock: Clock, list: ItemListPanel, features: FeaturePanel, charts: ChartPanel, coordinates: CoordinatesPanel,
    startMeasuring: () -> Unit,
) {
    val view = demo.scene.view
    val pointer = PointerInput(demo)
    demo.selecting.onPick = list::showPicked
    val mouse = object : MouseAdapter() {
        private var lastX = 0
        private var lastY = 0

        override fun mousePressed(event: MouseEvent) {
            // Takes the keyboard back from the list.
            map.requestFocusInWindow()
            lastX = event.x
            lastY = event.y
            val scale = map.pixelRatio.toDouble()
            if (SwingUtilities.isLeftMouseButton(event)) {
                pointer.press(event.x * scale, event.y * scale)
            } else if (SwingUtilities.isRightMouseButton(event)) {
                if (demo.activeTool == null && coordinates.isVisible) {
                    demo.coordinates.markAt(event.x * scale, event.y * scale)
                } else {
                    pointer.rightClick(event.x * scale, event.y * scale, clock.millis().toInt())
                }
            }
        }

        override fun mouseClicked(event: MouseEvent) {
            // A tool decides by itself what a click does.
            if (!SwingUtilities.isLeftMouseButton(event) || demo.activeTool != null) return
            val scale = map.pixelRatio
            val item = demo.itemAt(event.x * scale, event.y * scale, clock.millis().toInt())
            if (item >= 0) {
                list.pick(item, event)
                demo.services.clearPicked()
                demo.charts.clearPicked()
            } else if (demo.services.pickAt(event.x * scale, event.y * scale)) {
                demo.charts.clearPicked()
            } else {
                demo.charts.pickAt(event.x * scale, event.y * scale)
            }
        }

        override fun mouseReleased(event: MouseEvent) {
            demo.selecting.heldMode = when {
                event.isAltDown -> PickMode.REMOVE
                event.isShiftDown || event.isControlDown || event.isMetaDown -> PickMode.ADD
                else -> null
            }
            pointer.release()
            demo.selecting.heldMode = null
        }

        override fun mouseDragged(event: MouseEvent) {
            val scale = map.pixelRatio.toDouble()
            pointer.move((event.x - lastX) * scale, (event.y - lastY) * scale)
            lastX = event.x
            lastY = event.y
        }

        override fun mouseMoved(event: MouseEvent) {
            val scale = map.pixelRatio.toDouble()
            pointer.hover(event.x * scale, event.y * scale)
            demo.coordinates.pointAt(event.x * scale, event.y * scale)
        }

        override fun mouseExited(event: MouseEvent) {
            demo.coordinates.pointAt(Double.NaN, Double.NaN)
            demo.activeTool?.leave()
        }

        override fun mouseWheelMoved(event: MouseWheelEvent) {
            val scale = map.pixelRatio.toDouble()
            view.zoom(1.2.pow(-event.preciseWheelRotation), event.x * scale, event.y * scale)
        }
    }
    map.addMouseListener(mouse)
    map.addMouseMotionListener(mouse)
    map.addMouseWheelListener(mouse)
    map.addKeyListener(object : KeyAdapter() {
        override fun keyTyped(event: KeyEvent) = demo.debugKey(event.keyChar)

        override fun keyPressed(event: KeyEvent) {
            if (event.keyCode == KeyEvent.VK_M) startMeasuring()
            if (event.keyCode == KeyEvent.VK_0) view.showAll()
            if (event.keyCode == KeyEvent.VK_W) demo.showsGlobe = !demo.showsGlobe
            if (event.keyCode == KeyEvent.VK_B) demo.nextBackground(map.pixelRatio)
            if (event.keyCode == KeyEvent.VK_T) demo.nextTerrain()
            if (event.keyCode == KeyEvent.VK_O) demo.chooseContours(if (demo.terrain.contourChoice == 0) 1 else 0)
            if (event.keyCode == KeyEvent.VK_S) demo.switchSymbols()
            if (event.keyCode == KeyEvent.VK_H) demo.showsHeadings = !demo.showsHeadings
            if (event.keyCode == KeyEvent.VK_L) demo.switchLabels()
            TOOL_KEYS[event.keyCode]?.let(demo::press)
            if (event.keyCode == KeyEvent.VK_D) {
                demo.use(demo.drawing)
                demo.drawing.nextTool()
            }
            if (event.keyCode == KeyEvent.VK_C) demo.use(demo.tactical)
            if (event.keyCode == KeyEvent.VK_R) {
                if (demo.measuring.isActive) demo.measuring.nextMode() else demo.use(demo.measuring)
            }
            if (event.keyCode == KeyEvent.VK_A) {
                if (demo.selecting.isActive) demo.selecting.nextTool() else demo.use(demo.selecting)
            }
            if (event.keyCode == KeyEvent.VK_V) {
                if (demo.sighting.isActive) demo.sighting.nextMode() else demo.startSighting()
            }
            if (event.keyCode == KeyEvent.VK_F) features.isVisible = !features.isVisible
            if (event.keyCode == KeyEvent.VK_N) charts.isVisible = !charts.isVisible
            if (event.keyCode == KeyEvent.VK_P) coordinates.isVisible = !coordinates.isVisible
            if (event.keyCode == KeyEvent.VK_X) demo.drawing.addExamples()
            if (event.keyCode == KeyEvent.VK_G) demo.groupItems(demo.scene.clustering == null, map.pixelRatio)
            val projection = event.keyCode - KeyEvent.VK_1
            if (projection in Demo.PROJECTIONS.indices) demo.changeProjection(projection)
        }
    })
}
