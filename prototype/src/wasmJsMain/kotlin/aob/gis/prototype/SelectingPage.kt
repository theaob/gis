@file:OptIn(kotlin.js.ExperimentalJsExport::class)

package aob.gis.prototype

import aob.gis.map.AreaTool
import aob.gis.table.PickMode

/* The functions that selecting.mjs calls. */

private val selecting get() = demo.selecting

@JsExport
fun setSelecting(on: Boolean) {
    if (on) demo.use(selecting) else if (selecting.isActive) demo.use(null)
}

/** @param name an [AreaTool]. */
@JsExport
fun chooseAreaTool(name: String) {
    selecting.selector.tool = AreaTool.valueOf(name)
}

/** What the next area does with what is highlighted already. @param name a [PickMode]. */
@JsExport
fun choosePickMode(name: String) {
    selecting.mode = PickMode.valueOf(name)
}

/** The same for as long as a key is held down. @param name a [PickMode], or an empty text without a key. */
@JsExport
fun holdPickMode(name: String) {
    selecting.heldMode = if (name.isEmpty()) null else PickMode.valueOf(name)
}

/** Returns true if the drag that follows draws an area, and false if it moves the map. */
@JsExport
fun selectingDown(x: Double, y: Double, touchRadius: Double): Boolean =
    selecting.down(x.toFloat(), y.toFloat(), touchRadius.toFloat())

@JsExport
fun selectingMove(x: Double, y: Double): Unit = selecting.move(x.toFloat(), y.toFloat())

@JsExport
fun selectingUp(x: Double, y: Double): Unit = selecting.up(x.toFloat(), y.toFloat())

@JsExport
fun cancelSelectingPointer(): Unit = selecting.cancelPointer()

/** Corners of the unfinished polygon. */
@JsExport
fun areaCornerCount(): Int = selecting.selector.cornerCount

/** Closes the polygon. Returns false if that is not possible yet. */
@JsExport
fun finishArea(): Boolean = selecting.selector.finish()

@JsExport
fun removeAreaCorner(): Boolean = selecting.selector.removeLastCorner()

/** Drops the unfinished area. Returns false if there was none. */
@JsExport
fun cancelArea(): Boolean = selecting.key(ToolKey.CANCEL)
