package aob.gis.prototype

import aob.gis.projection.WebMercator
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.round
import kotlin.math.sin
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.TimeSource

/**
 * Takes the map through the same steps on every platform and reports the frame times.
 *
 * Call [frameStarted] at the start of each frame with the time since the frame before, and
 * [frameFinished] when the drawing calls are done. Afterwards the map shows what it did before.
 *
 * @param surface what draws the map and on which computer, for the top of the report.
 * @param manyItems items in the last steps, which go beyond the goal.
 * @param speed above 1 for a shorter run that only shows that everything works.
 * @param findsCause true for other steps, which leave out one part of the map at a time. They tell what
 * slows a computer down.
 */
class Benchmark(
    private val demo: Demo,
    private val surface: String,
    private val items: Int = Demo.ITEM_COUNT,
    private val manyItems: Int = Demo.MAX_ITEM_COUNT,
    private val speed: Double = 1.0,
    private val findsCause: Boolean = false,
) {
    private enum class Motion { NONE, PAN, PROJECTIONS, GLOBE, STILL_GLOBE }

    private class Step(
        val name: String,
        val items: Int,
        val labels: LabelMode = LabelMode.NONE,
        val motion: Motion = Motion.NONE,
        val arrows: Boolean = false,
        val region: Boolean = false,
        val headings: Boolean = !arrows,
        val showsItems: Boolean = true,
        val showsLines: Boolean = true,
        /** Time in each frame in which the processor works for nothing. Some phones slow down when they have little to do. */
        val idleWorkMillis: Int = 0,
    )

    private val steps = if (findsCause) causeSteps() else listOf(
        Step("arrows, whole world", items, arrows = true),
        Step("symbols, whole world", items),
        Step("symbols, moving the map, labels", items, LabelMode.WHERE_THEY_FIT, Motion.PAN),
        Step("symbols, one region, all labels", items, LabelMode.ALL, region = true),
        Step("symbols, changing projection", items, motion = Motion.PROJECTIONS),
        Step("symbols, turning 3D globe", items, motion = Motion.GLOBE),
        Step("symbols, whole world", manyItems),
        Step("symbols, moving the map, labels", manyItems, LabelMode.WHERE_THEY_FIT, Motion.PAN),
    )

    private fun causeSteps() = listOf(
        Step("symbols, globe", items, motion = Motion.GLOBE),
        Step("symbols, globe stands still", items, motion = Motion.STILL_GLOBE),
        Step("symbols, globe, no heading lines", items, motion = Motion.GLOBE, headings = false),
        Step("arrows, globe", items, motion = Motion.GLOBE, arrows = true),
        Step("symbols, globe, no coastlines", items, motion = Motion.GLOBE, showsLines = false),
        Step("symbols hidden, globe", items, motion = Motion.GLOBE, showsItems = false),
        Step("symbols, globe, busy processor", items, motion = Motion.GLOBE, idleWorkMillis = 6),
        Step("symbols, world", items),
        Step("symbols, world, no heading lines", items, headings = false),
        Step("symbols, world, no coastlines", items, showsLines = false),
        Step("symbols hidden, world", items, showsItems = false),
        Step("symbols, world, busy processor", items, idleWorkMillis = 6),
        // Again, to see if the computer has become slower in the meantime.
        Step("symbols, globe, once more", items, motion = Motion.GLOBE),
    )

    private val before = Settings(demo)
    private var position = -1
    private var stepStart = 0.0
    private var isSettled = false
    private var lastChange = 0.0
    private var changeStarted = Double.NaN
    private var frames = 0
    private var lastWork = 0.0

    // Of the current step: the longest time between two frames, and how much of it was our own code.
    private var slowest = 0.0
    private var workInSlowest = 0.0
    private val changes = Samples()
    private val rows = ArrayList<String>()

    /** The report, or null while the benchmark still runs. */
    var report: String? = null
        private set

    /** What runs now, for people. */
    val progress: String get() = steps.getOrNull(position)?.let { "Measuring, ${position + 1} of ${steps.size}: ${title(it)}" }.orEmpty()

    init {
        // Every item is drawn on an empty map, so that results can be compared.
        demo.scene.itemLayer.resetSettings()
        demo.scene.lines.forEach { it.resetSettings() }
        demo.services.layers.forEach { it.shapes.isVisible = false }
        demo.scene.clustering = null
        demo.background.choose(0, 1f)
        demo.terrain.look = TerrainLook.HIDDEN
        demo.terrain.contourChoice = 0
        demo.feed.updatesPerSecond = 1.0
    }

    fun frameStarted(nowMillis: Double, intervalMillis: Double) {
        if (report != null) return
        if (position < 0) startStep(0, nowMillis)
        val elapsed = (nowMillis - stepStart) * speed
        if (!isSettled) {
            if (elapsed >= SETTLE_MILLIS) {
                isSettled = true
                frames = 0
                changes.clear()
                slowest = 0.0
                workInSlowest = 0.0
                demo.stats.clear()
            }
        } else if (frames > 0) {
            // The first interval still belongs to the time before.
            demo.stats.intervals.add(intervalMillis)
            if (intervalMillis > slowest) {
                slowest = intervalMillis
                workInSlowest = lastWork
            }
        }
        if (!changeStarted.isNaN()) {
            // The next frame starts only once the changed one has been handed over for display.
            if (isSettled) changes.add(nowMillis - changeStarted)
            changeStarted = Double.NaN
        }
        if (elapsed >= SETTLE_MILLIS + MEASURE_MILLIS && frames > 1) {
            finishStep()
            if (position == steps.lastIndex) {
                report = report()
                before.restore()
                return
            }
            startStep(position + 1, nowMillis)
        }
        move(steps[position].motion, nowMillis, (nowMillis - stepStart) * speed / (SETTLE_MILLIS + MEASURE_MILLIS))
        frames++
        val idleWork = steps[position].idleWorkMillis
        if (idleWork > 0) {
            val end = TimeSource.Monotonic.markNow() + idleWork.milliseconds
            while (end.hasNotPassedNow()) Unit
        }
    }

    fun frameFinished(workMillis: Double) {
        lastWork = workMillis
        if (report == null) demo.stats.work.add(workMillis)
    }

    /** Stops early, without a report. */
    fun cancel() {
        if (report == null) before.restore()
    }

    private fun startStep(next: Int, nowMillis: Double) {
        position = next
        stepStart = nowMillis
        lastChange = nowMillis
        isSettled = false
        val step = steps[next]
        if (demo.itemCount != step.items) demo.itemCount = step.items
        val source = demo.symbolSource
        if (step.arrows || source == null) demo.showArrows() else if (!demo.showsSymbols) demo.showSymbols(source)
        demo.showsHeadings = step.headings
        demo.scene.itemLayer.isVisible = step.showsItems
        demo.scene.lines.forEach { it.isVisible = step.showsLines }
        demo.labelMode = step.labels
        demo.showFlat(0)
        val view = demo.scene.view
        view.showAll()
        if (step.region) view.lookAt(33.0, 38.0, 1000.0)
        if (step.motion == Motion.GLOBE || step.motion == Motion.STILL_GLOBE) demo.scene.showGlobe(0)
    }

    private fun move(motion: Motion, nowMillis: Double, progress: Double) {
        when (motion) {
            Motion.NONE, Motion.STILL_GLOBE -> Unit
            Motion.PAN -> pan(progress)
            Motion.GLOBE -> demo.scene.view.lookAt(-180 + 360 * progress, 30 * sin(progress * 2 * PI))
            Motion.PROJECTIONS -> if ((nowMillis - lastChange) * speed >= CHANGE_EVERY_MILLIS) {
                lastChange = nowMillis
                changeStarted = nowMillis
                demo.changeProjection((demo.projection + 1) % Demo.PROJECTIONS.size)
            }
        }
    }

    /** Circles over Europe while zooming in and out, always in Web Mercator. */
    private fun pan(progress: Double) {
        check(demo.scene.view.projection === WebMercator)
        val angle = progress * 4 * PI
        demo.scene.view.lookAt(
            longitude = 20 + 25 * cos(angle),
            latitude = 40 + 15 * sin(angle),
            metresPerPixel = 6000 + 5000 * cos(angle * 1.5),
        )
    }

    private fun finishStep() {
        val intervals = demo.stats.intervals
        val slow = intervals.percentile(0.95)
        val cells = listOf(
            ms(intervals.percentile(0.5)), ms(slow), ms(intervals.max), ms(workInSlowest), ms(demo.stats.work.percentile(0.5)),
            if (slow <= SMOOTH_MILLIS) "yes" else "NO",
        )
        rows += "${"${position + 1}".padEnd(2)} ${title(steps[position]).padEnd(NAME_WIDTH)}" + cells.joinToString("") { it.padStart(CELL_WIDTH) }
        if (changes.size > 0) {
            rows += "   One projection change: median ${ms(changes.percentile(0.5))}, slowest ${ms(changes.max)}, ${changes.size} changes"
        }
    }

    private fun report(): String {
        val view = demo.scene.view
        val head = listOf("Median", "95% within", "Slowest", "Ours of it", "Processor", "Smooth").joinToString("") { it.padStart(CELL_WIDTH) }
        return """
            |The AoB's GIS 0.1, measurement of the map
            |$surface
            |${view.width} x ${view.height} pixels, ${demo.staticPoints} points of coastlines and grid, one update per second for each item
            |${if (demo.symbolSource == null) "Without the military symbols, which were not loaded\n" else ""}${if (speed == 1.0) "" else "A short run, only to see that everything works\n"}
            |${"Time per frame in milliseconds".padEnd(NAME_WIDTH + 3)}$head
            |${rows.joinToString("\n")}
            |
            |Ours of it: the part of the slowest frame that our own code took. The rest is the graphics driver and the system.
            |Processor: the part of our own code. The graphics card works on after that.
            |Smooth: 95% of the frames are fast enough for 60 per second.
        """.trimMargin()
    }

    private fun title(step: Step): String =
        "${step.items.toString().reversed().chunked(3).joinToString(",").reversed()} ${step.name}"

    private fun ms(value: Double): String {
        val tenths = round(value * 10).toLong()
        return "${tenths / 10}.${tenths % 10}"
    }

    /** What the user had on the map. */
    private class Settings(private val demo: Demo) {
        private val items = demo.itemCount
        private val symbols = demo.showsSymbols
        private val headings = demo.showsHeadings
        private val labels = demo.labelMode
        private val updates = demo.feed.updatesPerSecond
        private val background = Background.NAMES.indexOf(demo.background.name)
        private val terrain = demo.terrain.look
        private val projection = demo.projection
        private val globe = demo.showsGlobe
        private val layers = demo.scene.layers.map { Triple(it, it.name, LayerSettings(it)) }

        fun restore() {
            demo.itemCount = items
            val source = demo.symbolSource
            if (symbols && source != null) demo.showSymbols(source) else demo.showArrows()
            demo.showsHeadings = headings
            demo.labelMode = labels
            demo.feed.updatesPerSecond = updates
            // A file can't be opened again from here.
            if (background > 0) demo.background.choose(background, 1f)
            demo.terrain.look = terrain
            restoreLayers()
            demo.showFlat(projection)
            demo.scene.view.showAll()
            if (globe) demo.scene.showGlobe(0)
            demo.stats.clear()
        }

        /** The background is a new layer now, with the name of the old one. */
        private fun restoreLayers() {
            var place = 0
            for ((old, name, settings) in layers) {
                val scene = demo.scene
                val layer = scene.layers.firstOrNull { it === old || name.isNotEmpty() && it.name == name } ?: continue
                settings.applyTo(layer)
                scene.moveLayer(layer, place++)
            }
        }
    }

    private companion object {
        /** Time for a new step to load, before anything counts. */
        const val SETTLE_MILLIS = 2000.0
        const val MEASURE_MILLIS = 6000.0
        const val CHANGE_EVERY_MILLIS = 500.0

        /** One frame at 60 per second, and a little for clocks that are not exact. */
        const val SMOOTH_MILLIS = 17.0
        const val NAME_WIDTH = 42
        const val CELL_WIDTH = 12
    }
}
