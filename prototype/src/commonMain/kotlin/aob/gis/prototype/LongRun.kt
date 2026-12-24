package aob.gis.prototype

import aob.gis.drawing.DrawingTool
import aob.gis.drawing.ShapeEditor
import aob.gis.map.AreaTool
import aob.gis.table.Filter
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.round
import kotlin.math.sin

/**
 * Runs the map for hours with a live feed, and tells whether its memory grows.
 *
 * A simulated operator does the same things in every round of two minutes. At the end of a round the map is
 * as it was at the start, so any two readings of the memory can be compared.
 *
 * Call [frameStarted] at the start of each frame. When [wantsReading] is true, clean up the memory, measure it
 * and call [addReading].
 *
 * @param surface what draws the map and on which computer, for the top of the report.
 * @param minutes how long the map has to run. Time without frames, such as while the computer sleeps, does not count.
 */
class LongRun(
    private val demo: Demo,
    private val surface: String,
    val minutes: Double,
    private val items: Int,
) {
    /** @param second when it happens in each round. */
    private class Step(val second: Double, val run: () -> Unit)

    private class Reading(val minute: Double, val data: Double, val program: Double)

    /** What one line of the report covers. */
    private class Part {
        val readings = ArrayList<Reading>()
        var updates = 0L
        var frames = 0
        var medianMillis = 0.0
        var slowMillis = 0.0
        var slowestMillis = 0.0
    }

    private val view get() = demo.scene.view
    private val steps = operator().sortedBy { it.second }
    private var nextStep = 0
    private var round = 0
    private var activeMillis = 0.0
    private var skipsInterval = true
    private var lastUpdates = demo.feed.updates

    private val readings = ArrayList<Reading>()
    private val partMinutes = if (minutes >= 120) 60.0 else minutes / 8
    private val parts = arrayListOf(Part())

    /** Of the last part. There is only one, because the test must not fill the memory itself. */
    private val intervals = Histogram()

    // Times in which nothing was drawn.
    private var pauses = 0
    private var pausedMillis = 0.0

    /** True when the map waits for [addReading]. */
    var wantsReading = false
        private set

    /** True after the last reading. */
    var isFinished = false
        private set

    /** Readings so far. The report changes with each one. */
    val readingCount: Int get() = readings.size

    val progress: String
        get() = if (isFinished) "Test finished" else "Long test, ${duration(activeMillis / 60_000)} of ${duration(minutes)}"

    init {
        require(minutes >= SHORTEST_MINUTES) { "A test needs at least $SHORTEST_MINUTES minutes" }
        demo.use(null)
        demo.background.choose(0, 1f)
        demo.feed.updatesPerSecond = 1.0
        demo.itemCount = items
        backToStart()
    }

    fun frameStarted(intervalMillis: Double) {
        if (isFinished) return
        val updates = demo.feed.updates
        val part = parts.last()
        part.updates += updates - lastUpdates
        lastUpdates = updates
        if (intervalMillis.isNaN()) return
        if (intervalMillis > PAUSE_MILLIS) {
            pauses++
            pausedMillis += intervalMillis
        } else {
            activeMillis += intervalMillis
            // The clean-up before a reading stops the map, which is not its own fault.
            if (!skipsInterval) intervals.add(intervalMillis)
        }
        skipsInterval = false
        if (wantsReading) return
        val second = activeMillis / 1000 - round * ROUND_SECONDS
        while (nextStep < steps.size && steps[nextStep].second <= second) steps[nextStep++].run()
        move(second)
        if (second >= ROUND_SECONDS) wantsReading = true
    }

    /**
     * @param dataBytes what the map and the app keep in memory, after a clean-up.
     * @param programBytes memory of the program outside of that, such as that of the graphics driver.
     */
    fun addReading(dataBytes: Double, programBytes: Double) {
        if (!wantsReading) return
        wantsReading = false
        skipsInterval = true
        val minute = activeMillis / 60_000
        val reading = Reading(minute, dataBytes / MEGABYTE, programBytes / MEGABYTE)
        readings += reading
        val part = parts.last()
        part.readings += reading
        part.frames = intervals.count
        part.medianMillis = intervals.percentile(0.5)
        part.slowMillis = intervals.percentile(0.99)
        part.slowestMillis = intervals.max
        round = (activeMillis / 1000 / ROUND_SECONDS).toInt()
        nextStep = 0
        if (minute >= minutes) isFinished = true
        else if (minute >= parts.size * partMinutes) {
            parts += Part()
            intervals.clear()
        }
    }

    /** What an operator does in one round. It touches every feature that keeps something in memory. */
    private fun operator() = listOf(
        Step(4.0) { demo.background.choose(1, 1f) },
        // The map moves until 28.
        Step(28.0) {
            view.lookAt(33.0, 38.0, 1000.0)
            demo.labelMode = LabelMode.ALL
        },
        Step(34.0) {
            demo.labelMode = LabelMode.WHERE_THEY_FIT
            val labels = demo.labels
            for (item in 0 until LABELED_ITEMS) {
                labels?.move(item, 40f, 30f)
                labels?.set(item, ItemList.NOTE, "Round $round")
            }
        },
        Step(38.0) {
            demo.use(demo.selecting)
            demo.selecting.selector.tool = AreaTool.BOX
            drag(demo.selecting, 0.2f, 0.2f, 0.8f, 0.8f)
        },
        Step(41.0) {
            demo.list.selection.clear()
            for (item in 0 until LABELED_ITEMS) {
                demo.labels?.resetPosition(item)
                demo.labels?.clear(item)
            }
            demo.use(null)
        },
        Step(42.0) { demo.drawing.addExamples() },
        Step(45.0) {
            removeAll(demo.drawing.editor)
            demo.tactical.addExamples()
        },
        Step(48.0) {
            removeAll(demo.tactical.editor)
            demo.use(demo.measuring)
            demo.measuring.choose(DrawingTool.LINE)
            for ((x, y) in listOf(0.2f to 0.3f, 0.5f to 0.6f, 0.8f to 0.4f)) click(demo.measuring, x, y)
            demo.measuring.key(ToolKey.FINISH)
        },
        Step(52.0) {
            removeAll(demo.measuring.editor)
            demo.use(null)
        },
        Step(54.0) {
            view.lookAt(9.0, 46.5, 400.0)
            demo.terrain.look = TerrainLook.RELIEF
            demo.terrain.contourChoice = 1
        },
        Step(58.0) { demo.terrain.look = TerrainLook.SLOPE },
        Step(59.0) { demo.sighting.lookFrom(9.0, 46.5) },
        Step(61.0) { demo.sighting.clear() },
        Step(62.0) {
            demo.terrain.look = TerrainLook.HIDDEN
            demo.terrain.contourChoice = 0
            view.showAll()
            demo.groupItems(true, demo.pixelRatio)
        },
        // The map moves until 74.
        Step(74.0) { demo.groupItems(false, demo.pixelRatio) },
        Step(88.0) { demo.showsGlobe = true },
        // The globe turns until 98.
        Step(98.0) { demo.showsGlobe = false },
        Step(101.0) { demo.showArrows() },
        Step(103.0) { demo.symbolSource?.let(demo::showSymbols) },
        // Tracks are lost and found again.
        Step(105.0) { demo.itemCount = items * 4 / 5 },
        Step(108.0) { demo.itemCount = items },
        Step(110.0) {
            val table = demo.list.table
            table.sort(table.column("speed"), descending = true)
            table.setFilter(table.column("name"), Filter.Contains("HOS"))
        },
        Step(114.0) { backToStart() },
    ) + Demo.PROJECTIONS.indices.map { index ->
        // All of them from 76 to 86, and then the first one again.
        Step(76 + 10.0 * index / Demo.PROJECTIONS.size) { demo.changeProjection((index + 1) % Demo.PROJECTIONS.size) }
    }

    private fun backToStart() {
        demo.list.table.clearFilters()
        demo.list.table.sort(null)
        demo.background.choose(0, 1f)
        demo.terrain.look = TerrainLook.HIDDEN
        demo.terrain.contourChoice = 0
        if (demo.projection != 0 || demo.showsGlobe) demo.showFlat(0)
        demo.labelMode = LabelMode.WHERE_THEY_FIT
        view.showAll()
    }

    private fun move(second: Double) {
        when (second) {
            in 6.0..<28.0, in 64.0..<74.0 -> {
                val angle = second * PI / 8
                view.lookAt(20 + 25 * cos(angle), 40 + 15 * sin(angle), 6000 + 5000 * cos(angle * 1.5))
            }
            in 91.0..<98.0 -> if (view.isGlobe) view.lookAt(-180 + 360 * (second - 91) / 7, 20.0)
        }
    }

    private fun removeAll(editor: ShapeEditor) = editor.layer.ids.toList().forEach { editor.remove(it) }

    private fun click(tool: MapTool, x: Float, y: Float) = drag(tool, x, y, x, y)

    /** From one place of the screen to another, where 1 is its whole width or height. */
    private fun drag(tool: MapTool, fromX: Float, fromY: Float, toX: Float, toY: Float) {
        tool.move(fromX * view.width, fromY * view.height)
        tool.down(fromX * view.width, fromY * view.height, 8f)
        tool.move(toX * view.width, toY * view.height)
        tool.up(toX * view.width, toY * view.height)
    }

    /** How a kind of memory changed from the first part after the start to the last part. */
    private class Change(val first: Double, val last: Double, val allowed: Double) {
        val grows: Boolean get() = last - first > allowed
    }

    private fun change(share: Double, least: Double, value: (Reading) -> Double): Change? {
        // Caches fill and programs settle at first. This part doesn't count.
        val counted = readings.filter { it.minute > minutes / 8 }
        val size = counted.size / 4
        if (size < 1) return null
        // The lowest readings, because lists that are being refreshed add a few megabytes for a moment.
        val first = counted.take(size).minOf(value)
        return Change(first, counted.takeLast(size).minOf(value), max(least, first * share))
    }

    private val dataChange get() = change(DATA_SHARE, DATA_MEGABYTES) { it.data }
    private val programChange get() = change(PROGRAM_SHARE, PROGRAM_MEGABYTES) { it.program }

    /** True if the memory at the end is clearly more than at the start. Null before there is enough to compare. */
    val memoryGrows: Boolean?
        get() {
            return (dataChange ?: return null).grows || (programChange ?: return null).grows
        }

    /** The report so far. It says itself whether the test is complete. */
    fun report(): String {
        val ran = duration(activeMillis / 60_000)
        val result = when {
            !isFinished -> "NOT FINISHED. The map has run for $ran of ${duration(minutes)}. If the program is closed, the test ended here."
            memoryGrows == true -> "MEMORY GROWS. The map ran for $ran."
            minutes < FULL_MINUTES || items < Demo.ITEM_COUNT ->
                "No growth in $ran. This is a smaller run, not the test of ${duration(FULL_MINUTES)} with ${Demo.ITEM_COUNT} symbols."
            else -> "PASSED. The map ran for $ran and its memory did not grow."
        }
        val head = listOf("Map data", "Program", "Frames", "Median", "99% within", "Slowest", "Updates")
        val units = listOf("MB", "MB", "", "ms", "ms", "ms", "")
        return """
            |The AoB's GIS, long test with a live feed
            |$result
            |
            |$surface
            |${view.width} x ${view.height} pixels, $items military symbols, one update per second for each
            |${if (demo.symbolSource == null) "WITHOUT the military symbols, which were not loaded\n" else ""}
            |${"Until".padEnd(NAME_WIDTH)}${head.joinToString("") { it.padStart(CELL_WIDTH) }}
            |${"".padEnd(NAME_WIDTH)}${units.joinToString("") { it.padStart(CELL_WIDTH) }}
            |${rows().joinToString("\n")}
            |
            |${describe("Map data", dataChange)}
            |${describe("Program", programChange)}
            |Pauses, in which the map was hidden or the computer slept: $pauses, ${duration(pausedMillis / 60_000)} in all. They don't count as running time.
            |
            |Map data: what the map and the app keep in memory, after a clean-up. Median of the readings, one every two minutes.
            |Program: the rest of the program's memory, with the graphics driver.
            |The comparison takes the lowest reading of a quarter of the time. The first eighth is left out, because caches still fill then.
        """.trimMargin()
    }

    private fun rows(): List<String> = parts.filter { it.readings.isNotEmpty() }.map { part ->
        val cells = listOf(
            tenths(median(part.readings.map { it.data })), tenths(median(part.readings.map { it.program })),
            "${part.frames}", tenths(part.medianMillis), tenths(part.slowMillis), tenths(part.slowestMillis), "${part.updates}",
        )
        duration(part.readings.last().minute).padEnd(NAME_WIDTH) + cells.joinToString("") { it.padStart(CELL_WIDTH) }
    }

    private fun describe(name: String, change: Change?): String {
        if (change == null) return "$name: too early to compare"
        val difference = change.last - change.first
        return "$name: ${tenths(change.first)} MB at first, ${tenths(change.last)} MB at the end, " +
            "${if (difference >= 0) "+" else ""}${tenths(difference)} MB. Up to +${tenths(change.allowed)} MB counts as noise."
    }

    /** Counts times in steps of a tenth of a millisecond. Unlike [Samples] it never grows, which matters here. */
    private class Histogram {
        private val counts = IntArray(10_001)
        var count = 0
            private set
        var max = 0.0
            private set

        fun add(millis: Double) {
            counts[(millis * 10).toInt().coerceIn(0, counts.size - 1)]++
            count++
            max = max(max, millis)
        }

        fun clear() {
            counts.fill(0)
            count = 0
            max = 0.0
        }

        fun percentile(share: Double): Double {
            var seen = 0
            for (i in counts.indices) {
                seen += counts[i]
                if (seen == 0 || seen < share * count) continue
                return if (i < counts.size - 1) i / 10.0 else max
            }
            return 0.0
        }
    }

    companion object {
        /** The goal of the product plan. */
        const val FULL_MINUTES = 480.0

        /** Less has too few readings to compare. */
        const val SHORTEST_MINUTES = 14.0

        private const val ROUND_SECONDS = 120.0
        private const val PAUSE_MILLIS = 10_000.0
        private const val LABELED_ITEMS = 200
        private const val MEGABYTE = 1e6

        // More than this is growth. The rest is noise, for example from the garbage collector.
        private const val DATA_SHARE = 0.03
        private const val DATA_MEGABYTES = 2.0
        private const val PROGRAM_SHARE = 0.1
        private const val PROGRAM_MEGABYTES = 30.0

        private const val NAME_WIDTH = 12
        private const val CELL_WIDTH = 12

        private fun median(values: List<Double>): Double = values.sorted()[values.size / 2]

        private fun duration(minutes: Double): String {
            val whole = minutes.toInt()
            return if (whole < 60) "$whole min" else "${whole / 60} h ${whole % 60} min"
        }

        private fun tenths(value: Double): String {
            val tenths = round(value * 10).toLong()
            return "${if (tenths < 0) "-" else ""}${kotlin.math.abs(tenths) / 10}.${kotlin.math.abs(tenths) % 10}"
        }
    }
}
