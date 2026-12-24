package aob.gis.prototype

fun main(args: Array<String>) {
    // Windows would clear the map before each repaint, which flickers.
    System.setProperty("sun.awt.noerasebackground", "true")
    openAppWindow(args)
}
