package aob.gis.prototype

import java.io.File
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import kotlin.system.exitProcess

/*
 * What the measurement needs apart from the map itself. The steps are in Benchmark, which the web version uses too.
 */

/** Size of the map while it is measured, in the units of the window system. */
internal const val MEASURED_WIDTH = 1280
internal const val MEASURED_HEIGHT = 800

/** With `--benchmark` the program measures at once, prints the report and closes. */
internal fun measuresAtOnce(args: Array<String>) = "--benchmark" in args

/** With `--quick` the measurement takes a few seconds, only to see that everything works. */
internal fun startBenchmark(demo: Demo, version: String, graphics: String, args: Array<String>): Benchmark {
    val quick = "--quick" in args
    return Benchmark(demo, describeSurface(version, graphics), speed = if (quick) 10.0 else 1.0)
}

/** What draws the map and on which computer, for the top of a report. */
internal fun describeSurface(version: String, graphics: String): String {
    val card = graphics.lines().map(String::trim).filter(String::isNotEmpty).joinToString(", ")
    val computer = "${property("os.name")} ${property("os.version")}, ${property("os.arch")}, " +
        "${Runtime.getRuntime().availableProcessors()} processors, Java ${property("java.version")}"
    return "Desktop, $version\nGraphics: $card\nComputer: $computer"
}

private fun property(name: String) = System.getProperty(name).orEmpty()

internal val isMac = property("os.name").startsWith("Mac")
internal val isWindows = property("os.name").startsWith("Windows")

/** The place for a new report, in the user's home folder. A folder from before the product's new name stays in use. */
internal fun reportFile(name: String): File {
    val time = LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH.mm.ss"))
    val home = File(System.getProperty("user.home"))
    val folder = File(home, "AoB GIS measurements").takeIf(File::isDirectory) ?: File(home, "The AoB's GIS measurements")
    return File(folder, "$time $name.txt")
}

internal fun saveReport(file: File, report: String) {
    file.parentFile.mkdirs()
    file.writeText(report.lines().joinToString(System.lineSeparator()) + System.lineSeparator())
}

internal fun openInEditor(file: File) {
    val open = when {
        isMac -> listOf("open", "-t", file.path)
        isWindows -> listOf("notepad.exe", file.path)
        else -> listOf("xdg-open", file.path)
    }
    ProcessBuilder(open).redirectErrorStream(true).redirectOutput(ProcessBuilder.Redirect.DISCARD).start()
}

/** Saves a report in the user's home folder and shows it in the text editor. */
internal fun showReport(version: String, report: String) {
    val file = reportFile(version)
    try {
        saveReport(file, report)
        println("Saved as $file")
        openInEditor(file)
    } catch (problem: java.io.IOException) {
        System.err.println("The report could not be saved or shown: ${problem.message}")
    }
}

/** A program that was started with a double click has no other place to say what went wrong. */
internal fun <T> showingProblems(args: Array<String>, run: () -> T): T = try {
    run()
} catch (problem: Throwable) {
    if (LongTest.exits(args)) {
        problem.printStackTrace()
        exitProcess(1)
    }
    if (!measuresAtOnce(args)) showReport("problem", "The AoB's GIS stopped.\n\n${problem.stackTraceToString()}")
    throw problem
}
