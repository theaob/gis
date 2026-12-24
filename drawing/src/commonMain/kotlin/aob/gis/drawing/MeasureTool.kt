package aob.gis.drawing

import aob.gis.map.LabelFont
import aob.gis.map.LineForm
import aob.gis.map.MapScene
import aob.gis.map.PointForm
import aob.gis.map.PolygonForm
import aob.gis.map.Shape
import aob.gis.map.ShapeForm
import aob.gis.map.ShapeLayer
import aob.gis.map.ShapeStyle
import aob.gis.projection.Geodesic
import kotlin.math.hypot

/**
 * Lets a user measure distances, bearings and areas on the map, which shows them next to the lines.
 *
 * Give the pointer to the [editor], with [DrawingTool.LINE] for distances, [DrawingTool.POLYGON] for
 * areas, or [DrawingTool.SELECT] to change a measurement. Call [update] before each frame. It must
 * run on the thread that draws.
 *
 * @param font draws the numbers. Without it, only [current] tells them.
 * @param pixelScale the pixel ratio of the screen.
 */
public class MeasureTool(private val scene: MapScene, font: LabelFont?, pixelScale: Float = 1f) {
    /** The lines and areas. The numbers are shown and hidden with it. */
    public val layer: ShapeLayer = ShapeLayer(aboveItems = true).also {
        it.pixelScale = pixelScale
        scene.addShapes(it)
    }
    public val editor: ShapeEditor = ShapeEditor(scene, layer).apply {
        style = ShapeStyle(LINE_RGB, lineWidth = 2.5f, fillOpacity = 0.14f)
        greatCircle = true
        keepTool = true
    }

    /** The numbers, and a dot for each point. Above the handles of the editor. */
    private val texts = ShapeLayer(font, aboveItems = true).also {
        it.shownWith = layer
        it.pixelScale = pixelScale
        scene.addShapes(it)
    }

    public var units: MeasureUnits = MeasureUnits.METRIC

    /** What is measured now: the unfinished measurement, else the selected one, else the newest. */
    public val current: Measurement?
        get() {
            val form = editor.unfinishedForm
                ?: (layer[editor.selected] ?: layer.ids.lastOrNull()?.let(layer::get))?.form
            return form?.let(Measurement::of)
        }

    // What the texts were made for.
    private var shownLayer = -1
    private var shownRevision = -1
    private var shownScale = Double.NaN
    private var shownUnits: MeasureUnits? = null

    /** Writes the numbers again if a measurement, the units or the scale of the map have changed. */
    public fun update() {
        val scale = scene.view.metresPerPixel
        if (scale != shownScale) editor.refresh()
        if (layer.version == shownLayer && editor.revision == shownRevision && scale == shownScale && units == shownUnits) return
        shownLayer = layer.version
        shownRevision = editor.revision
        shownScale = scale
        shownUnits = units
        texts.clear()
        for (id in layer.ids) {
            val form = checkNotNull(layer[id]).form
            // The selected one has handles there.
            if (id != editor.selected) form.rings()[0].let { for (i in it.indices step 2) addDot(it[i], it[i + 1]) }
            addTexts(form)
        }
        editor.unfinishedForm?.let(::addTexts)
    }

    /** Removes all measurements. The editor can undo it one by one. */
    public fun clear() {
        editor.cancel()
        for (id in layer.ids) editor.remove(id)
    }

    /** Takes everything off the map. */
    public fun close() {
        editor.close()
        scene.removeShapes(layer)
        scene.removeShapes(texts)
    }

    private fun addTexts(form: ShapeForm) {
        if (form !is LineForm && form !is PolygonForm) return
        val measurement = Measurement.of(form)
        // The pointer has not left the first point yet.
        if (measurement.length == 0.0) return
        val ring = form.rings()[0]
        val points = ring.size / 2
        var shown = 0
        val middle = DoubleArray(2)
        measurement.legs.forEachIndexed { i, leg ->
            val next = (i + 1) % points
            if (leg.distance == 0.0 || !hasRoom(ring, i, next)) return@forEachIndexed
            Geodesic.destination(ring[2 * i], ring[2 * i + 1], leg.bearing, leg.distance / 2, middle)
            addText(middle[0], middle[1], legText(leg.distance, leg.bearing))
            shown++
        }
        if (form.isArea) {
            val center = form.center
            addText(center[0], center[1], summary(measurement))
        } else if (measurement.legs.size > 1 || shown == 0) {
            addText(ring[ring.size - 2], ring[ring.size - 1], summary(measurement))
        }
    }

    private fun legText(distance: Double, bearing: Double) = "${units.length(distance)}  ${MeasureUnits.bearing(bearing)}"

    /** The result in one or two lines. */
    public fun summary(measurement: Measurement): String {
        val length = units.length(measurement.length)
        val area = measurement.area
        return when {
            measurement.crossesItself -> "Lines cross, no area\nPerimeter $length"
            area != null -> "Area ${units.area(area)}\nPerimeter $length"
            measurement.legs.size > 1 -> "Total $length"
            else -> legText(measurement.length, measurement.legs[0].bearing)
        }
    }

    /** False if the text would be longer than its line on the screen. */
    private fun hasRoom(ring: DoubleArray, from: Int, to: Int): Boolean {
        val a = scene.view.toPixel(ring[2 * from], ring[2 * from + 1])
        val b = scene.view.toPixel(ring[2 * to], ring[2 * to + 1])
        val length = hypot(a[0] - b[0], a[1] - b[1])
        // An end behind the globe has no pixel, and then the line is long.
        return length.isNaN() || length >= TEXT_PIXELS * layer.pixelScale
    }

    private fun addDot(longitude: Double, latitude: Double) {
        texts.add(Shape(PointForm(longitude, latitude), ShapeStyle(LINE_RGB, lineWidth = 7f)))
    }

    private fun addText(longitude: Double, latitude: Double, text: String) {
        texts.add(Shape(PointForm(longitude, latitude), ShapeStyle(LINE_RGB, lineOpacity = 0f, lineWidth = 1f), text))
    }

    private companion object {
        const val LINE_RGB = 0xFFD166
        const val TEXT_PIXELS = 110f
    }
}
