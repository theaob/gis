package aob.gis.prototype

/**
 * Finds out which part of the desktop program takes more and more memory, with `--compare-memory`. It runs the long
 * test in several windows at once that differ in one thing each. Every window saves a report of its own.
 *
 * Other options, such as `--minutes=30`, go to each of them.
 */
internal object MemoryComparison {
    private val variants = listOf(
        "1 as before" to listOf("--unsteady-memory", "--direct3d"),
        "2 steady memory" to listOf("--direct3d"),
        "3 steady memory, no Direct3D" to emptyList(),
    )

    fun isWanted(args: Array<String>): Boolean = "--compare-memory" in args

    /** This program ends as soon as the others run. */
    fun start(args: Array<String>) = showingProblems(args) {
        val packed = System.getProperty("jpackage.app-path")
        // Started by Java itself and not as a packed program, it also needs the options of Java.
        val program = if (packed != null) listOf(packed) else listOf(
            ProcessHandle.current().info().command().orElseThrow(), "-XX:NativeMemoryTracking=summary",
            "-Duser.home=${System.getProperty("user.home")}", "-cp", System.getProperty("java.class.path"), "aob.gis.prototype.MainKt",
        )
        val others = args.filter { it != "--compare-memory" }
        for ((name, options) in variants) {
            val test = listOf("--long-test", "--only=desktop", "--maximized", "--name=$name")
            val process = ProcessBuilder(program + test + options + others).inheritIO()
            // With what a packed program leaves here, the next one takes its arguments for options of Java.
            process.environment().keys.removeIf { it.startsWith("_JPACKAGE") }
            process.start()
        }
    }
}
