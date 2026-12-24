package aob.gis.prototype

/** With `--map-only`, or on a Mac, it opens a window without the toolbar and the item list. */
fun main(args: Array<String>) {
    val isMac = System.getProperty("os.name").startsWith("Mac")
    if (isMac || "--map-only" in args) openMapWindow(args) else openAppWindow(args)
}
