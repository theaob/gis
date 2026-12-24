package aob.gis.prototype

import aob.gis.map.MapRenderer
import org.lwjgl.glfw.GLFW.*
import org.lwjgl.glfw.GLFWErrorCallback
import org.lwjgl.opengl.GL
import org.lwjgl.opengl.GL33C.GL_RENDERER
import org.lwjgl.opengl.GL33C.GL_VERSION
import org.lwjgl.opengl.GL33C.glGetString
import org.lwjgl.system.MemoryStack
import kotlin.math.pow
import kotlin.math.roundToInt

/**
 * The map alone, in a GLFW window with keys and no toolbar. It is for the Mac, where Swing and GLFW can't
 * both have a window, and OpenGL inside a Swing window has not been tried yet.
 */
internal fun openMapWindow(args: Array<String>) = showingProblems(args) {
    // Only draws letters and symbols into pictures here. Its windows would wait for the thread that GLFW uses.
    System.setProperty("java.awt.headless", "true")
    run(args)
}

private fun run(args: Array<String>) {
    GLFWErrorCallback.createPrint(System.err).set()
    check(glfwInit()) { "GLFW could not start" }
    glfwWindowHint(GLFW_CONTEXT_VERSION_MAJOR, 3)
    glfwWindowHint(GLFW_CONTEXT_VERSION_MINOR, 3)
    glfwWindowHint(GLFW_OPENGL_PROFILE, GLFW_OPENGL_CORE_PROFILE)
    glfwWindowHint(GLFW_OPENGL_FORWARD_COMPAT, GLFW_TRUE)
    glfwWindowHint(GLFW_SAMPLES, 4)
    // As large as other windows on screens with large text.
    glfwWindowHint(GLFW_SCALE_TO_MONITOR, GLFW_TRUE)
    var window = glfwCreateWindow(WINDOW_WIDTH, WINDOW_HEIGHT, "AoB GIS: $HELP", 0, 0)
    if (window == 0L) {
        // Some graphics cards can't smooth edges this way.
        glfwWindowHint(GLFW_SAMPLES, 0)
        window = glfwCreateWindow(WINDOW_WIDTH, WINDOW_HEIGHT, "AoB GIS: $HELP", 0, 0)
    }
    check(window != 0L) { "No window with OpenGL 3.3 could be opened" }
    glfwMakeContextCurrent(window)
    glfwSwapInterval(1)
    GL.createCapabilities()

    val (width, height) = framebufferSize(window)
    val demo = createDemo(width, height, pixelRatio(window))
    val renderer = MapRenderer(OpenGlDevice(), demo.scene, Demo.BACKGROUND)
    val clock = Clock()
    var benchmark: Benchmark? = null
    fun startMeasuring() {
        if (benchmark != null) return
        glfwRestoreWindow(window)
        val scale = if (pixelsPerUnit(window) > 1) 1f else pixelRatio(window)
        glfwSetWindowSize(window, (MEASURED_WIDTH * scale).roundToInt(), (MEASURED_HEIGHT * scale).roundToInt())
        // Without waiting for the screen, the time between two frames is the time that a frame takes.
        glfwSwapInterval(0)
        benchmark = startBenchmark(demo, "OpenGL", "${glGetString(GL_RENDERER)}, OpenGL ${glGetString(GL_VERSION)}", args)
    }
    fun stopMeasuring() {
        benchmark?.cancel()
        benchmark = null
        glfwSwapInterval(1)
    }
    listenToInput(window, demo, clock, { benchmark != null }, ::startMeasuring, ::stopMeasuring)
    demo.openFile(args)

    if (measuresAtOnce(args)) startMeasuring()
    var lastFrame = clock.millis()
    var lastTitle = 0.0
    var lastProgress = ""
    while (!glfwWindowShouldClose(window)) {
        val running = benchmark
        val started = clock.millis()
        val interval = started - lastFrame
        lastFrame = started
        val (pixelWidth, pixelHeight) = framebufferSize(window)
        demo.scene.view.resize(pixelWidth, pixelHeight)
        demo.background.update()
        demo.drawing.update()
        demo.terrain.update()
        if (running != null) running.frameStarted(started, interval) else demo.stats.intervals.add(interval)
        demo.feed.advance(started, SimulatedFeed.LONGEST_MILLIS)
        renderer.draw(started.toInt(), demo.itemSize(pixelRatio(window)), demo.iconScale())
        val work = clock.millis() - started
        if (running != null) running.frameFinished(work) else demo.stats.work.add(work)
        glfwSwapBuffers(window)
        glfwPollEvents()
        val report = running?.report
        if (report != null) {
            println(report)
            if (measuresAtOnce(args)) break
            stopMeasuring()
            showReport("OpenGL", report)
        } else if (running != null) {
            // Only at the start of a step, because a new title takes time from the frame.
            if (running.progress != lastProgress) {
                glfwSetWindowTitle(window, "AoB GIS. ${running.progress}. Leave the window in front. Escape stops.")
            }
            lastProgress = running.progress
        } else if (started - lastTitle > 1000 && demo.stats.intervals.size > 0) {
            lastTitle = started
            lastProgress = ""
            val rate = (1000 / demo.stats.intervals.percentile(0.5)).roundToInt()
            glfwSetWindowTitle(window, "AoB GIS, ${demo.describe()}, $rate fps: $HELP")
            demo.stats.clear()
        }
    }
    glfwDestroyWindow(window)
    glfwTerminate()
}

private val DRAWING_KEYS = mapOf(
    GLFW_KEY_D to DrawingKey.NEXT_TOOL, GLFW_KEY_ENTER to DrawingKey.FINISH, GLFW_KEY_ESCAPE to DrawingKey.CANCEL,
    GLFW_KEY_DELETE to DrawingKey.REMOVE, GLFW_KEY_BACKSPACE to DrawingKey.REMOVE, GLFW_KEY_Z to DrawingKey.UNDO,
    GLFW_KEY_Y to DrawingKey.REDO, GLFW_KEY_X to DrawingKey.EXAMPLES,
)

private fun listenToInput(
    window: Long, demo: Demo, clock: Clock, isMeasuring: () -> Boolean, startMeasuring: () -> Unit, stopMeasuring: () -> Unit,
) {
    val view = demo.scene.view
    val pointer = PointerInput(demo)
    var lastX = 0.0
    var lastY = 0.0
    // GLFW reports the pointer in window units, which differ from pixels on some screens.
    glfwSetMouseButtonCallback(window) { _, button, action, _ ->
        val scale = pixelsPerUnit(window)
        val x = lastX * scale
        val y = lastY * scale
        when {
            isMeasuring() -> Unit
            button == GLFW_MOUSE_BUTTON_LEFT -> if (action == GLFW_PRESS) pointer.press(x, y) else pointer.release()
            action == GLFW_PRESS -> pointer.rightClick(x, y, clock.millis().toInt())
        }
    }
    glfwSetCursorPosCallback(window) { _, x, y ->
        val scale = pixelsPerUnit(window)
        if (!isMeasuring()) {
            pointer.move((x - lastX) * scale, (y - lastY) * scale)
            pointer.hover(x * scale, y * scale)
        }
        lastX = x
        lastY = y
    }
    glfwSetScrollCallback(window) { _, _, scroll ->
        val scale = pixelsPerUnit(window)
        if (!isMeasuring()) view.zoom(1.2.pow(scroll), lastX * scale, lastY * scale)
    }
    glfwSetCharCallback(window) { _, character -> if (!isMeasuring()) demo.debugKey(character.toChar()) }
    glfwSetKeyCallback(window) { _, key, _, action, _ ->
        if (isMeasuring()) {
            if (action == GLFW_PRESS && key == GLFW_KEY_ESCAPE) stopMeasuring()
        } else if (action == GLFW_PRESS) {
            if (key == GLFW_KEY_M) startMeasuring()
            if (key == GLFW_KEY_0) view.showAll()
            if (key == GLFW_KEY_W) demo.showsGlobe = !demo.showsGlobe
            if (key == GLFW_KEY_B) demo.nextBackground(pixelRatio(window))
            if (key == GLFW_KEY_T) demo.nextTerrain()
            if (key == GLFW_KEY_S) demo.switchSymbols()
            if (key == GLFW_KEY_H) demo.showsHeadings = !demo.showsHeadings
            if (key == GLFW_KEY_L) demo.switchLabels()
            DRAWING_KEYS[key]?.let(demo::drawingKey)
            if (key == GLFW_KEY_G) demo.groupItems(demo.scene.clustering == null, pixelRatio(window))
            val projection = key - GLFW_KEY_1
            if (projection in Demo.PROJECTIONS.indices) demo.changeProjection(projection)
        }
    }
}

private fun framebufferSize(window: Long): Pair<Int, Int> = MemoryStack.stackPush().use { stack ->
    val width = stack.mallocInt(1)
    val height = stack.mallocInt(1)
    glfwGetFramebufferSize(window, width, height)
    width[0] to height[0]
}

private fun pixelsPerUnit(window: Long): Double = MemoryStack.stackPush().use { stack ->
    val width = stack.mallocInt(1)
    glfwGetWindowSize(window, width, null)
    framebufferSize(window).first / maxOf(width[0], 1).toDouble()
}

private fun pixelRatio(window: Long): Float = MemoryStack.stackPush().use { stack ->
    val scale = stack.mallocFloat(1)
    glfwGetWindowContentScale(window, scale, null)
    scale[0]
}
