package aob.gis.prototype

fun main(args: Array<String>) {
    // Windows would clear the map before each repaint, which flickers.
    System.setProperty("sun.awt.noerasebackground", "true")
    // On Windows, drawing the user interface with Direct3D takes about 100 MB and makes the map wait now and then,
    // up to a fifth of a second. The map itself uses OpenGL.
    if ("--direct3d" !in args) System.setProperty("sun.java2d.d3d", "false")
    when {
        MemoryComparison.isWanted(args) -> MemoryComparison.start(args)
        "--memory" in args -> println(ProgramMemory.describe())
        else -> openAppWindow(args)
    }
}
