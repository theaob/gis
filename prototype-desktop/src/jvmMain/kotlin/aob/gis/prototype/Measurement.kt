package aob.gis.prototype

import java.io.File
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

/*
 * What the measurement needs apart from the map itself, the same for both desktop versions. The steps
 * are in Benchmark, which the web version uses too.
 */

/** Size of the map while it is measured, in the units of the window system. */
internal const val MEASURED_WIDTH = 1280
internal const val MEASURED_HEIGHT = 800

/** With `--benchmark` the program measures at once, prints the report and closes. */
internal fun measuresAtOnce(args: Array<String>) = "--benchmark" in args

/** With `--quick` the measurement takes a few seconds, only to see that everything works. */
internal fun startBenchmark(demo: Demo, version: String, graphics: String, args: Array<String>): Benchmark {
    val quick = "--quick" in args
    val card = graphics.lines().map(String::trim).filter(String::isNotEmpty).joinToString(", ")
    val computer = "${property("os.name")} ${property("os.version")}, ${property("os.arch")}, " +
        "${Runtime.getRuntime().availableProcessors()} processors, Java ${property("java.version")}"
    return Benchmark(demo, "Desktop, $version\nGraphics: $card\nComputer: $computer", speed = if (quick) 10.0 else 1.0)
}

private fun property(name: String) = System.getProperty(name).orEmpty()

/** Saves a report in the user's home folder and shows it in the text editor. */
internal fun showReport(version: String, report: String) {
    val folder = File(System.getProperty("user.home"), "AoB GIS measurements")
    val time = LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH.mm.ss"))
    val file = File(folder, "$time $version.txt")
    try {
        folder.mkdirs()
        file.writeText(report.lines().joinToString(System.lineSeparator()) + System.lineSeparator())
        println("Saved as $file")
        val system = property("os.name").lowercase()
        val open = when {
            system.startsWith("mac") -> listOf("open", "-t", file.path)
            system.startsWith("windows") -> listOf("notepad.exe", file.path)
            else -> listOf("xdg-open", file.path)
        }
        ProcessBuilder(open).redirectErrorStream(true).redirectOutput(ProcessBuilder.Redirect.DISCARD).start()
    } catch (problem: java.io.IOException) {
        System.err.println("The report could not be saved or shown: ${problem.message}")
    }
}

/** A program that was started with a double click has no other place to say what went wrong. */
internal fun <T> showingProblems(version: String, args: Array<String>, run: () -> T): T = try {
    run()
} catch (problem: Throwable) {
    if (!measuresAtOnce(args)) showReport("$version problem", "AoB GIS, $version stopped.\n\n${problem.stackTraceToString()}")
    throw problem
}
