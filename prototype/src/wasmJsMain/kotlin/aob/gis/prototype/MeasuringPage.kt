@file:OptIn(kotlin.js.ExperimentalJsExport::class)

package aob.gis.prototype

import aob.gis.drawing.DrawingTool

/* The functions that measuring.mjs calls. */

private val measuring get() = demo.measuring

@JsExport
fun setMeasuring(on: Boolean) {
    if (on) demo.use(measuring) else if (measuring.isActive) demo.use(null)
}

@JsExport
fun measuringState(): String = measuring.describe()

/** Names of the units, one per line: the key for [chooseMeasuringUnits], a space and the name for people. */
@JsExport
fun measuringUnits(): String = Measuring.UNITS.joinToString("\n") { "${it.first.name} ${it.second}" }

@JsExport
fun chooseMeasuringUnits(name: String) {
    measuring.tool.units = Measuring.UNITS.first { it.first.name == name }.first
}

/** @param name `LINE` for distances, `POLYGON` for areas or `SELECT` to change a measurement. */
@JsExport
fun chooseMeasuringMode(name: String): Unit = measuring.choose(DrawingTool.valueOf(name))

/** Returns true if the drag that follows belongs to the measuring, not to the map. */
@JsExport
fun measuringDown(x: Double, y: Double, touchRadius: Double): Boolean =
    measuring.down(x.toFloat(), y.toFloat(), touchRadius.toFloat())

@JsExport
fun measuringMove(x: Double, y: Double): Unit = measuring.move(x.toFloat(), y.toFloat())

@JsExport
fun measuringUp(x: Double, y: Double): Unit = measuring.up(x.toFloat(), y.toFloat())

@JsExport
fun measuringCancelPointer(): Unit = measuring.cancelPointer()

@JsExport
fun removeMeasuringPoint(x: Double, y: Double): Unit = measuring.secondClick(x.toFloat(), y.toFloat())

/** @param name of a [ToolKey]. Returns false if it does nothing now. */
@JsExport
fun measuringKey(name: String): Boolean = measuring.key(ToolKey.valueOf(name))

@JsExport
fun clearMeasuring(): Unit = measuring.tool.clear()
