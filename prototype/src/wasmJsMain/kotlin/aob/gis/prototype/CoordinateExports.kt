@file:OptIn(kotlin.js.ExperimentalJsExport::class)

package aob.gis.prototype

import aob.gis.coordinates.AngleStyle
import aob.gis.epsg.CoordinateSystem
import aob.gis.epsg.EpsgRegister

/* The functions that coordinates.mjs calls. Lines are separated by \n and their parts by \t. */

private val coordinates get() = demo.coordinates

/** @param text the contents of epsg.txt. */
@JsExport
fun setRegister(text: String) {
    coordinates.register = EpsgRegister.read(text)
}

/** Who owns the register. */
@JsExport
fun registerNotice(): String = coordinates.register?.notice.orEmpty()

/** The pixel that the pointer is on, or `NaN` if it left the map. */
@JsExport
fun coordinatesPointAt(x: Double, y: Double): Unit = coordinates.pointAt(x, y)

/** What the position belongs to, then one line per notation with its name and the position. */
@JsExport
fun coordinateRows(): String =
    (listOf(coordinates.subject) + coordinates.rows().map { (name, text) -> "$name\t$text" }).joinToString("\n")

/** @param style 0 for degrees, 1 for minutes, 2 for seconds. */
@JsExport
fun chooseAngles(style: Int) {
    coordinates.angles = AngleStyle.entries[style]
}

/** Moves the map to a position. Returns how it was understood, or a line that begins with `!` and tells what is wrong. */
@JsExport
fun goToPosition(text: String): String = if (coordinates.goTo(text)) coordinates.found else "!${coordinates.problem}"

@JsExport
fun markPosition(x: Double, y: Double): Unit = coordinates.markAt(x, y)

@JsExport
fun clearMark(): Unit = coordinates.clearMark()

@JsExport
fun hasMark(): Boolean = coordinates.hasMark

private fun line(system: CoordinateSystem) = "${system.code}\t${system.name}"

/** Number and name of the systems with these words, or of those for the marked place or the middle of the map without a text. */
@JsExport
fun searchSystems(text: String): String = coordinates.search(text).joinToString("\n", transform = ::line)

/** Chooses a system, or none with 0. */
@JsExport
fun chooseSystem(code: Int): Unit = coordinates.choose(code)

/** Number, name, 1 if the datum shift is known, and what there is to know about the datum. */
@JsExport
fun chosenSystem(): String = coordinates.converter?.system?.let {
    "${line(it)}\t${if (coordinates.isShiftKnown) 1 else 0}\t${coordinates.datumText}"
}.orEmpty()

@JsExport
fun showSystemOnMap(): Unit = coordinates.showOnMap()
