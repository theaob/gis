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
import kotlin.time.DurationUnit
import kotlin.time.TimeSource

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
 * @param timeOfDay the time on the clock, to compare slow frames with other programs.
 */
class LongRun(
    private val demo: Demo,
    private val surface: String,
    val minutes: Double,
    private val items: Int,
    private val timeOfDay: () -> String,
) {
    /** What the time of a frame is spent on. The last two overlap with the others. */
    enum class Part(internal val title: String) {
        ACTION("Action"), UPDATE("Update"), FEED("Feed"), DRAW("Draw"), SHOW("Show"), LIST("List"),
        CLEAN_UP("Clean-up"), PROCESSOR("Processor"),
    }

    /** @param second when it happens in each round. */
    private class Step(val second: Double, val name: String, val run: () -> Unit = {})

    private class Reading(val minute: Double, val data: Double, val program: Double, val more: DoubleArray)

    /** The slow frames after the same step. */
    private class SlowFrames(val name: String) {
        var count = 0
        var millis = 0.0
        var minute = 0.0
        var time = ""
        var secondsAfter = 0.0
        var parts = DoubleArray(0)
    }

    /** What one line of the report covers, an hour in the full test. */
    private class Hour {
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
    private val hourMinutes = if (minutes >= 120) 60.0 else minutes / 8
    private val hours = arrayListOf(Hour())

    /** Of the last part. There is only one, because the test must not fill the memory itself. */
    private val intervals = Histogram()

    // Times in which nothing was drawn.
    private var pauses = 0
    private var pausedMillis = 0.0

    private val slowFrames = LinkedHashMap<String, SlowFrames>()

    /** Names of the values that some programs add to a reading. */
    private var moreNames = emptyList<String>()

    /** Milliseconds of the running frame for each [Part]. [frameStarted] starts it again, so fill it after that. */
    val times = DoubleArray(Part.entries.size)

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
        val hour = hours.last()
        hour.updates += updates - lastUpdates
        lastUpdates = updates
        if (intervalMillis.isNaN()) return
        if (intervalMillis > PAUSE_MILLIS) {
            pauses++
            pausedMillis += intervalMillis
        } else {
            activeMillis += intervalMillis
            // The clean-up before a reading stops the map, which is not its own fault.
            if (!skipsInterval) {
                intervals.add(intervalMillis)
                if (intervalMillis > SLOW_MILLIS) addSlowFrame(intervalMillis)
            }
        }
        times.fill(0.0)
        skipsInterval = false
        if (wantsReading) return
        val second = activeMillis / 1000 - round * ROUND_SECONDS
        val began = TimeSource.Monotonic.markNow()
        while (nextStep < steps.size && steps[nextStep].second <= second) steps[nextStep++].run()
        move(second)
        times[Part.ACTION.ordinal] = began.elapsedNow().toDouble(DurationUnit.MILLISECONDS)
        if (second >= ROUND_SECONDS) wantsReading = true
    }

    /** The frame that has just ended was slow. */
    private fun addSlowFrame(millis: Double) {
        val step = steps.getOrNull(nextStep - 1)
        // Pictures and files are loaded in the first round.
        val name = if (readings.isEmpty()) "Loading, in the first round" else step?.name ?: "A new round"
        val slow = slowFrames.getOrPut(name) { SlowFrames(name) }
        slow.count++
        if (millis <= slow.millis) return
        slow.millis = millis
        slow.minute = activeMillis / 60_000
        slow.time = timeOfDay()
        slow.secondsAfter = (activeMillis - millis) / 1000 - round * ROUND_SECONDS - (step?.second ?: 0.0)
        slow.parts = times.copyOf()
    }

    /**
     * @param dataBytes what the map and the app keep in memory, after a clean-up.
     * @param programBytes memory of the program outside of that, such as that of the graphics driver.
     * @param more other values with their names, for the report. Always the same ones.
     */
    fun addReading(dataBytes: Double, programBytes: Double, more: List<Pair<String, Double>> = emptyList()) {
        if (!wantsReading) return
        wantsReading = false
        skipsInterval = true
        val minute = activeMillis / 60_000
        val reading = Reading(minute, dataBytes / MEGABYTE, programBytes / MEGABYTE, DoubleArray(more.size) { more[it].second })
        moreNames = more.map { it.first }
        readings += reading
        val hour = hours.last()
        hour.readings += reading
        hour.frames = intervals.count
        hour.medianMillis = intervals.percentile(0.5)
        hour.slowMillis = intervals.percentile(0.99)
        hour.slowestMillis = intervals.max
        round = (activeMillis / 1000 / ROUND_SECONDS).toInt()
        nextStep = 0
        if (minute >= minutes) isFinished = true
        else if (minute >= hours.size * hourMinutes) {
            hours += Hour()
            intervals.clear()
        }
    }

    /** What an operator does in one round. It touches every feature that keeps something in memory. */
    private fun operator() = listOf(
        Step(4.0, "Blue Marble appears") { demo.background.choose(1, 1f) },
        Step(6.0, "The map moves"),
        Step(28.0, "Closer view, all labels") {
            view.lookAt(33.0, 38.0, 1000.0)
            demo.labelMode = LabelMode.ALL
        },
        Step(34.0, "Labels move and change") {
            demo.labelMode = LabelMode.WHERE_THEY_FIT
            val labels = demo.labels
            for (item in 0 until LABELED_ITEMS) {
                labels?.move(item, 40f, 30f)
                labels?.set(item, ItemList.NOTE, "Round $round")
            }
        },
        Step(38.0, "Selecting with a box") {
            demo.use(demo.selecting)
            demo.selecting.selector.tool = AreaTool.BOX
            drag(demo.selecting, 0.2f, 0.2f, 0.8f, 0.8f)
        },
        Step(41.0, "Selection ends") {
            demo.list.selection.clear()
            for (item in 0 until LABELED_ITEMS) {
                demo.labels?.resetPosition(item)
                demo.labels?.clear(item)
            }
            demo.use(null)
        },
        Step(42.0, "Shapes appear") { demo.drawing.addExamples() },
        Step(45.0, "Tactical graphics appear") {
            removeAll(demo.drawing.editor)
            demo.tactical.addExamples()
        },
        Step(48.0, "Measuring") {
            removeAll(demo.tactical.editor)
            demo.use(demo.measuring)
            demo.measuring.choose(DrawingTool.LINE)
            for ((x, y) in listOf(0.2f to 0.3f, 0.5f to 0.6f, 0.8f to 0.4f)) click(demo.measuring, x, y)
            demo.measuring.key(ToolKey.FINISH)
        },
        Step(52.0, "Measuring ends") {
            removeAll(demo.measuring.editor)
            demo.use(null)
        },
        Step(54.0, "Terrain and contours appear") {
            view.lookAt(9.0, 46.5, 400.0)
            demo.terrain.look = TerrainLook.RELIEF
            demo.terrain.contourChoice = 1
        },
        Step(58.0, "Slope map") { demo.terrain.look = TerrainLook.SLOPE },
        Step(59.0, "Line of sight") { demo.sighting.lookFrom(9.0, 46.5) },
        Step(61.0, "Line of sight ends") { demo.sighting.clear() },
        Step(62.0, "Terrain ends, grouping starts") {
            demo.terrain.look = TerrainLook.HIDDEN
            demo.terrain.contourChoice = 0
            view.showAll()
            demo.groupItems(true, demo.pixelRatio)
        },
        Step(64.0, "The map moves, with groups"),
        Step(74.0, "Grouping ends") { demo.groupItems(false, demo.pixelRatio) },
        Step(88.0, "Globe") { demo.showsGlobe = true },
        Step(91.0, "The globe turns"),
        Step(98.0, "Globe ends") { demo.showsGlobe = false },
        Step(101.0, "Arrows") { demo.showArrows() },
        Step(103.0, "Symbols") { demo.symbolSource?.let(demo::showSymbols) },
        // Tracks are lost and found again.
        Step(105.0, "Fewer items") { demo.itemCount = items * 4 / 5 },
        Step(108.0, "All items") { demo.itemCount = items },
        Step(110.0, "Sorting and filtering") {
            val table = demo.list.table
            table.sort(table.column("speed"), descending = true)
            table.setFilter(table.column("name"), Filter.Contains("HOS"))
        },
        Step(114.0, "Back to the start") { backToStart() },
    ) + Demo.PROJECTIONS.indices.map { index ->
        // All of them from 76 to 86, and then the first one again.
        val next = (index + 1) % Demo.PROJECTIONS.size
        Step(76 + 10.0 * index / Demo.PROJECTIONS.size, Demo.PROJECTIONS[next].first) { demo.changeProjection(next) }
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

    /** Whether growth slows down, which tells a leak from memory that settles. */
    private fun describeSpeed(): String {
        val counted = readings.filter { it.minute > minutes / 8 }
        val size = counted.size / 4
        if (size < 1) return ""
        val lowest = List(4) { quarter -> counted.subList(quarter * size, (quarter + 1) * size).minOf { it.program } }
        val hours = size * ROUND_SECONDS / 3600
        val speeds = listOf(lowest[1] - lowest[0], lowest[3] - lowest[2]).map { signed(it / hours) }
        return "Program, per hour: ${speeds[0]} MB from the first to the second quarter, ${speeds[1]} MB from the third to the last."
    }

    /** The slowest frame after each step, and where its time went. */
    private fun describeSlowFrames(): String {
        if (slowFrames.isEmpty()) return "No frame took more than ${SLOW_MILLIS.toInt()} ms."
        val shown = slowFrames.values.sortedByDescending { it.millis }.take(SLOW_ROWS)
        // Not every program can measure everything.
        val parts = Part.entries.filter { part -> shown.any { it.parts[part.ordinal] >= 0.05 } }
        val (inside, across) = parts.partition { it < Part.CLEAN_UP }
        val head = listOf("Count", "Slowest", "At", "Clock", "After") + inside.map { it.title } + "Else" + across.map { it.title }
        val rows = shown.map { slow ->
            val cells = listOf("${slow.count}", tenths(slow.millis), clock(slow.minute), slow.time, "${tenths(slow.secondsAfter)} s") +
                inside.map { tenths(slow.parts[it.ordinal]) } +
                tenths(max(0.0, slow.millis - inside.sumOf { slow.parts[it.ordinal] })) +
                across.map { tenths(slow.parts[it.ordinal]) }
            slow.name.padEnd(STEP_WIDTH) + cells.joinToString("") { it.padStart(SLOW_CELL_WIDTH) }
        }
        return "Frames of more than ${SLOW_MILLIS.toInt()} ms, by what the map was told to do before them. Times are milliseconds of the slowest one.\n" +
            "".padEnd(STEP_WIDTH) + head.joinToString("") { it.padStart(SLOW_CELL_WIDTH) } + "\n" + rows.joinToString("\n")
    }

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
        val head = listOf("Map data", "Program", "Frames", "Median", "99% within", "Slowest", "Updates") + moreNames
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
            |${describeSpeed()}
            |Pauses, in which the map was hidden or the computer slept: $pauses, ${duration(pausedMillis / 60_000)} in all. They don't count as running time.
            |
            |${describeSlowFrames()}
            |
            |Map data: what the map and the app keep in memory, after a clean-up. Median of the readings, one every two minutes.
            |Program: the rest of the program's memory, with the graphics driver.
            |The comparison takes the lowest reading of a quarter of the time. The first eighth is left out, because caches still fill then.
            |
            |At: running time, as hours, minutes and seconds. After: time since the map was told to do it.
            |Action: doing it. Update: loading pictures, terrain and charts. Feed: new positions. Draw: preparing and drawing the map.
            |Show: waiting for the graphics driver and the screen. List: the item list. Else: the rest. In the browser it has Show and List in it.
            |Clean-up: pauses of Java to clean up its memory. Processor: how long the thread that draws was computing, not waiting.
        """.trimMargin()
    }

    private fun rows(): List<String> = hours.filter { it.readings.isNotEmpty() }.map { hour ->
        val cells = listOf(
            tenths(median(hour.readings.map { it.data })), tenths(median(hour.readings.map { it.program })),
            "${hour.frames}", tenths(hour.medianMillis), tenths(hour.slowMillis), tenths(hour.slowestMillis), "${hour.updates}",
        ) + moreNames.indices.map { index -> tenths(median(hour.readings.map { it.more[index] })) }
        duration(hour.readings.last().minute).padEnd(NAME_WIDTH) + cells.joinToString("") { it.padStart(CELL_WIDTH) }
    }

    private fun describe(name: String, change: Change?): String {
        if (change == null) return "$name: too early to compare"
        return "$name: ${tenths(change.first)} MB at first, ${tenths(change.last)} MB at the end, " +
            "${signed(change.last - change.first)} MB. Up to +${tenths(change.allowed)} MB counts as noise."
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

        /** A pause that an operator notices. */
        private const val SLOW_MILLIS = 100.0
        private const val SLOW_ROWS = 20
        private const val STEP_WIDTH = 30
        private const val SLOW_CELL_WIDTH = 10

        private const val NAME_WIDTH = 12
        private const val CELL_WIDTH = 12

        private fun median(values: List<Double>): Double = values.sorted()[values.size / 2]

        private fun duration(minutes: Double): String {
            val whole = minutes.toInt()
            return if (whole < 60) "$whole min" else "${whole / 60} h ${whole % 60} min"
        }

        private fun clock(minutes: Double): String {
            val seconds = (minutes * 60).toInt()
            return listOf(seconds / 3600, seconds / 60 % 60, seconds % 60).joinToString(":") { "$it".padStart(2, '0') }
        }

        private fun signed(value: Double) = (if (value >= 0) "+" else "") + tenths(value)

        private fun tenths(value: Double): String {
            val tenths = round(value * 10).toLong()
            return "${if (tenths < 0) "-" else ""}${kotlin.math.abs(tenths) / 10}.${kotlin.math.abs(tenths) % 10}"
        }
    }
}
