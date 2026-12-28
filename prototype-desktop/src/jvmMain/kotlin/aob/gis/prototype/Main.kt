package aob.gis.prototype

fun main(args: Array<String>) {
    // Windows would clear the map before each repaint, which flickers.
    System.setProperty("sun.awt.noerasebackground", "true")
    // Only to find out what takes memory. See MemoryComparison.
    if ("--no-direct3d" in args) System.setProperty("sun.java2d.d3d", "false")
    when {
        MemoryComparison.isWanted(args) -> MemoryComparison.start(args)
        "--memory" in args -> println(ProgramMemory.describe())
        else -> openAppWindow(args)
    }
}
