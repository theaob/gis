@file:OptIn(kotlin.js.ExperimentalJsExport::class)

package aob.gis.prototype

import aob.gis.symbols.Amplifier
import aob.gis.symbols.Size
import aob.gis.symbols.loadSymbolSource

/* The functions that tactical.mjs calls. */

private val tactical get() = demo.tactical

@JsExport
fun setTactical(on: Boolean) {
    if (on) demo.use(tactical) else if (tactical.isActive) demo.use(null)
}

/** Loads the symbols, unless they are there already. [onDone] gets an empty text, or what went wrong. */
@JsExport
fun loadTactical(onDone: (String) -> Unit) {
    if (tactical.source != null) return onDone("")
    loadSymbolSource(
        onReady = {
            tactical.source = it
            onDone("")
        },
        onError = onDone,
    )
}

/** Goes up when [tacticalState] has something new. */
@JsExport
fun tacticalVersion(): Int = tactical.version

@JsExport
fun tacticalState(): String = tactical.describe()

@JsExport
fun tacticalTypes(): String = tactical.describeTypes()

/** Names of the sides, one per line. */
@JsExport
fun tacticalSides(): String = Tactical.Side.entries.joinToString("\n") { "${it.name} ${it.title}" }

@JsExport
fun tacticalSizes(): String = Tactical.SIZES.joinToString("\n") { it.name }

@JsExport
fun chooseTactical(entity: String) {
    tactical.types.find { it.entity == entity }?.let(tactical::choose)
}

@JsExport
fun setTacticalSide(name: String): Unit = tactical.changeSide(Tactical.Side.valueOf(name))

@JsExport
fun setTacticalPlanned(planned: Boolean): Unit = tactical.changePlanned(planned)

@JsExport
fun setTacticalSize(name: String): Unit = tactical.changeSize(Size.valueOf(name))

@JsExport
fun setTacticalText(field: String, text: String): Unit = tactical.changeText(Amplifier.valueOf(field), text)

/** Returns true if the drag that follows belongs to the tool, not to the map. */
@JsExport
fun tacticalDown(x: Double, y: Double, touchRadius: Double): Boolean =
    tactical.down(x.toFloat(), y.toFloat(), touchRadius.toFloat())

@JsExport
fun tacticalMove(x: Double, y: Double): Unit = tactical.move(x.toFloat(), y.toFloat())

@JsExport
fun tacticalUp(x: Double, y: Double): Unit = tactical.up(x.toFloat(), y.toFloat())

@JsExport
fun tacticalCancelPointer(): Unit = tactical.cancelPointer()

@JsExport
fun removeTacticalPoint(x: Double, y: Double): Unit = tactical.secondClick(x.toFloat(), y.toFloat())

/** @param name of a [ToolKey]. Returns false if there is nothing to cancel. */
@JsExport
fun tacticalKey(name: String): Boolean = tactical.key(ToolKey.valueOf(name))

@JsExport
fun addTacticalExamples(): Unit = tactical.addExamples()

@JsExport
fun saveTactical(): String = tactical.save()

/** Adds the graphics of a GeoJSON text. Returns what went wrong, or an empty text. */
@JsExport
fun openTactical(text: String): String = tactical.open(text)
