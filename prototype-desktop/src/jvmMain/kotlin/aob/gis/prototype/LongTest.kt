package aob.gis.prototype

import org.lwjgl.opengl.GL33C.glIsBuffer
import org.lwjgl.opengl.GL33C.glIsTexture
import java.io.File
import java.io.IOException
import java.lang.management.ManagementFactory
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import kotlin.system.exitProcess

/**
 * The test that runs for eight hours, with `--long-test`. It runs in the normal window of the program and, at the same
 * time, in a browser. Each has a report of its own, which is saved again every two minutes.
 *
 * - `--minutes=30` makes it shorter, and `--items=5000` easier, for a computer without a graphics card.
 * - `--only=desktop` or `--only=browser` leaves out the other one.
 * - `--exit` ends the program after the test, with the exit code 1 if the memory grew.
 * - `--name=text` goes into the report, to tell several tests at once apart.
 * - `--browser=path` names the browser. Without it, Edge or Chrome is used.
 */
internal class LongTest private constructor(private val args: Array<String>) {
    private val only = option("only")
    private val minutes = option("minutes")?.toDouble() ?: LongRun.FULL_MINUTES
    private val exits = exits(args)

    /** Tells several tests at once apart. */
    private val name = option("name")?.let { ", $it" }.orEmpty()

    private val items = option("items")?.toInt() ?: Demo.ITEM_COUNT

    /** True if the map in the window of the program is tested. */
    val runsHere: Boolean = only != "browser"
    private val runsInBrowser = only != "desktop"

    private val waiting = HashSet<String>()
    private var hasFailed = false

    private var run: LongRun? = null
    private var shownProgress = ""
    private val hereFile = reportFile("long test, desktop$name")

    private val cleaners = ManagementFactory.getGarbageCollectorMXBeans()
    private val threads = ManagementFactory.getThreadMXBean()
    private var lastCleaned = 0L
    private var lastComputed = 0L

    private fun option(name: String) = args.firstOrNull { it.startsWith("--$name=") }?.substringAfter('=')

    init {
        if (runsHere) waiting += HERE
        if (runsInBrowser) openBrowser()
        Thread {
            while (isWaitingFor(HERE) || isWaitingFor(BROWSER)) {
                StayAwake.forNow()
                Thread.sleep(AWAKE_MILLIS)
            }
        }.apply { isDaemon = true }.start()
    }

    private fun openBrowser() {
        waiting += BROWSER
        val file = reportFile("long test, browser")
        val browser = BrowserMap(
            minutes,
            items,
            save = { save(BROWSER, file, it, isFinished = NOT_FINISHED !in it) },
            fail = { failed(file, "The test in the browser stopped. $it") },
        )
        try {
            browser.open(args)
        } catch (problem: Exception) {
            failed(file, "The test in the browser could not start. ${problem.message}")
            return
        }
        Thread {
            while (browser.isOpen) Thread.sleep(1000)
            if (isWaitingFor(BROWSER)) failed(file, "The browser was closed before the end of its test.")
        }.apply { isDaemon = true }.start()
    }

    /** What was measured until now stays in the file. */
    private fun failed(file: File, problem: String) {
        if (!isWaitingFor(BROWSER)) return
        val before = if (file.exists()) "\n\n${file.readText()}" else ""
        hasFailed = true
        save(BROWSER, file, problem + before, isFinished = true)
    }

    @Synchronized
    private fun isWaitingFor(name: String) = name in waiting

    @Synchronized
    private fun save(name: String, file: File, report: String, isFinished: Boolean) {
        try {
            saveReport(file, report)
        } catch (problem: IOException) {
            System.err.println("The report could not be saved: ${problem.message}")
        }
        if (exits && !isFinished) println("$name: ${report.lines()[1]}")
        if (!isFinished || !waiting.remove(name)) return
        println("$report\n\nSaved as $file\n")
        System.out.flush()
        if (GROWS in report) hasFailed = true
        if (!exits) {
            try {
                openInEditor(file)
            } catch (problem: IOException) {
                System.err.println("The report could not be shown: ${problem.message}")
            }
        } else if (waiting.isEmpty()) {
            // Not from here, because the end of the program waits for this thread's locks.
            Thread { exitProcess(if (hasFailed) 1 else 0) }.start()
        }
    }

    /** Call it at the start of each frame. */
    fun frameStarted(demo: Demo, graphics: () -> String, intervalMillis: Double, showProgress: (String) -> Unit) {
        if (!runsHere) return
        val run = run ?: start(demo, graphics())
        if (run.isFinished) return
        val cleaned = cleaners.sumOf { it.collectionTime }
        val computed = if (threads.isCurrentThreadCpuTimeSupported) threads.currentThreadCpuTime else 0L
        spent(LongRun.Part.CLEAN_UP, (cleaned - lastCleaned).toDouble())
        spent(LongRun.Part.PROCESSOR, (computed - lastComputed) / 1e6)
        lastCleaned = cleaned
        lastComputed = computed
        run.frameStarted(intervalMillis)
        if (run.progress != shownProgress) {
            shownProgress = run.progress
            showProgress(shownProgress)
        }
        if (!run.wantsReading) return
        run.addReading(
            ProgramMemory.cleanedHeap().toDouble(), ProgramMemory.outsideHeap().toDouble(),
            listOf("Java, MB" to ProgramMemory.ofJava() / 1e6, "Textures" to countTextures(), "Buffers" to countBuffers()) + ProgramMemory.heaps() + ProgramMemory.blocks(),
        )
        save(HERE, hereFile, run.report(), run.isFinished)
        if (run.isFinished) showProgress(run.progress)
    }

    /** Call it during a frame, after [frameStarted]. */
    fun spent(part: LongRun.Part, millis: Double) {
        run?.times?.set(part.ordinal, millis)
    }

    // Names of removed ones are given out again, so a leak shows even if there are more than these.
    private fun countTextures() = (1..MOST_NAMES).count(::glIsTexture).toDouble()
    private fun countBuffers() = (1..MOST_NAMES).count(::glIsBuffer).toDouble()

    private fun start(demo: Demo, graphics: String): LongRun {
        // Loads it. The test shows it later.
        demo.chooseTerrain(TerrainLook.RELIEF)
        demo.terrain.look = TerrainLook.HIDDEN
        return LongRun(demo, describeSurface("OpenGL$name", graphics), minutes, items) {
            LocalTime.now().truncatedTo(ChronoUnit.SECONDS).format(DateTimeFormatter.ISO_LOCAL_TIME)
        }.also { run = it }
    }

    companion object {
        private const val HERE = "desktop"
        private const val BROWSER = "browser"

        /** Shorter than the shortest time after which Windows switches off the screen. */
        private const val AWAKE_MILLIS = 30_000L
        private const val MOST_NAMES = 10_000
        private const val NOT_FINISHED = "NOT FINISHED"
        private const val GROWS = "MEMORY GROWS"

        /** True if nobody sits in front of the program. */
        fun exits(args: Array<String>): Boolean = "--long-test" in args && "--exit" in args

        fun from(args: Array<String>): LongTest? = if ("--long-test" in args) LongTest(args) else null
    }
}
