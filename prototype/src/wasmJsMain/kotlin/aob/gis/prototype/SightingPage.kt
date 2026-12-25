@file:OptIn(kotlin.js.ExperimentalJsExport::class)

package aob.gis.prototype

/* The functions that sighting.mjs calls. */

private val sighting get() = demo.sighting

@JsExport
fun setSighting(on: Boolean) {
    if (on) demo.use(sighting) else if (sighting.isActive) demo.use(null)
}

@JsExport
fun sightingState(): String = sighting.describe()

/** The profile for a chart of this many pixels as JSON, or an empty text. */
@JsExport
fun sightingChart(width: Int): String = sighting.describeChart(width)

/** @param name of a [SightMode]. */
@JsExport
fun chooseSightingMode(name: String) {
    sighting.mode = SightMode.valueOf(name)
}

/** Heights in metres above the ground, and the radius in kilometres. */
@JsExport
fun chooseSightingHeights(observer: Double, target: Double, radius: Double) {
    sighting.observerHeight = observer
    sighting.targetHeight = target
    sighting.radius = radius * 1000
}

@JsExport
fun chooseSightingRadar(on: Boolean) {
    sighting.isRadar = on
}

/** Whether the antenna stands still, and degrees: from north, from side to side, and above the horizontal. */
@JsExport
fun chooseSightingBeam(isFixed: Boolean, bearing: Double, width: Double, lowest: Double, highest: Double) {
    sighting.isFixed = isFixed
    sighting.bearing = bearing
    sighting.beamWidth = width
    sighting.limitAngles(lowest, highest)
}

/** @param color 0xRRGGBB. */
@JsExport
fun changeSightingTarget(index: Int, height: Double, color: Int) {
    sighting.setTargetHeight(index, height)
    if (sighting.targets.getOrNull(index)?.rgb != color) sighting.setTargetColor(index, color)
}

@JsExport
fun addSightingTarget(): Unit = sighting.addTarget()

@JsExport
fun removeSightingTarget(index: Int): Unit = sighting.removeTarget(index)

/** Whether the targets are above the sea, and not above the ground. */
@JsExport
fun measureSightingFromSea(on: Boolean) {
    sighting.isAboveSea = on
}

/** Shows a viewshed or an antenna below the pointer before the click. */
@JsExport
fun followSightingPointer(on: Boolean) {
    sighting.followsPointer = on
}

/** @param index of one of the analyses in [sightingState]. */
@JsExport
fun selectSighting(index: Int): Unit = sighting.select(index)

@JsExport
fun removeSighting(index: Int): Unit = sighting.remove(index)

/** @param indices of antennas in [sightingState], with commas between them. */
@JsExport
fun mergeSightings(indices: String): Unit = sighting.merge(indices.split(',').map { it.toInt() })

/** Takes merged antennas apart, or a single one out of them. */
@JsExport
fun splitSighting(index: Int): Unit = sighting.split(index)

@JsExport
fun showSightingOverlap(on: Boolean) {
    sighting.showsOverlap = on
}

@JsExport
fun clearSightings(): Unit = sighting.clear()

/** The pointer left the map. */
@JsExport
fun sightingLeave(): Unit = sighting.leave()

/** Shows a place of the profile on the map. @param place one of the chart, or -1 for none. */
@JsExport
fun markSighting(place: Int) {
    sighting.marked = place
}

/** Returns true if the drag that follows belongs to the tool, not to the map. */
@JsExport
fun sightingDown(x: Double, y: Double, touchRadius: Double): Boolean =
    sighting.down(x.toFloat(), y.toFloat(), touchRadius.toFloat())

@JsExport
fun sightingMove(x: Double, y: Double): Unit = sighting.move(x.toFloat(), y.toFloat())

@JsExport
fun sightingUp(x: Double, y: Double): Unit = sighting.up(x.toFloat(), y.toFloat())

@JsExport
fun sightingCancelPointer(): Unit = sighting.cancelPointer()

/** @param name of a [ToolKey]. Returns false if it does nothing now. */
@JsExport
fun sightingKey(name: String): Boolean = sighting.key(ToolKey.valueOf(name))
