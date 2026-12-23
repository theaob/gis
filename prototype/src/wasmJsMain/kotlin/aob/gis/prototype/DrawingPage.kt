@file:OptIn(kotlin.js.ExperimentalJsExport::class)

package aob.gis.prototype

import aob.gis.drawing.DrawingTool
import aob.gis.map.FillPattern
import aob.gis.map.LineDash

/* The functions that drawing.mjs calls. */

private val drawing get() = demo.drawing

@JsExport
fun setDrawing(on: Boolean) {
    drawing.isActive = on
}

/** Goes up when [drawingState] has something new. */
@JsExport
fun drawingVersion(): Int = drawing.version

@JsExport
fun drawingState(): String = drawing.describe()

@JsExport
fun drawingText(): String = drawing.selectedShape?.text ?: ""

/** Returns true if the drag that follows belongs to the drawing, not to the map. */
@JsExport
fun drawingDown(x: Double, y: Double, touchRadius: Double): Boolean {
    drawing.editor.touchRadius = touchRadius.toFloat()
    return drawing.editor.pointerDown(x.toFloat(), y.toFloat())
}

@JsExport
fun drawingMove(x: Double, y: Double): Unit = drawing.editor.pointerMove(x.toFloat(), y.toFloat())

@JsExport
fun drawingUp(x: Double, y: Double): Unit = drawing.editor.pointerUp(x.toFloat(), y.toFloat())

@JsExport
fun drawingCancelPointer(): Unit = drawing.editor.pointerCancel()

@JsExport
fun removeDrawingPoint(x: Double, y: Double): Boolean = drawing.editor.removePointAt(x.toFloat(), y.toFloat())

@JsExport
fun chooseDrawingTool(name: String) {
    drawing.editor.tool = DrawingTool.valueOf(name)
}

@JsExport
fun finishDrawing() {
    drawing.editor.finish()
}

@JsExport
fun cancelDrawing() {
    if (drawing.editor.isDrawing) drawing.editor.cancel() else drawing.editor.tool = DrawingTool.SELECT
}

@JsExport
fun undoDrawing(): Unit = drawing.editor.undo()

@JsExport
fun redoDrawing(): Unit = drawing.editor.redo()

@JsExport
fun removeDrawing() {
    drawing.editor.remove(drawing.editor.selected)
}

@JsExport
fun setDrawingText(text: String): Unit = drawing.changeText(text)

/** Changes one part of the style. Colours are `rrggbb`. */
@JsExport
fun setDrawingStyle(part: String, value: String): Unit = drawing.changeStyle { style ->
    when (part) {
        "line" -> style.copy(lineRgb = value.toInt(16))
        "width" -> style.copy(lineWidth = value.toFloat())
        "dash" -> style.copy(dash = LineDash.valueOf(value))
        "fill" -> style.copy(fillRgb = value.toInt(16))
        "opacity" -> style.copy(fillOpacity = value.toFloat())
        "pattern" -> style.copy(fillPattern = FillPattern.valueOf(value))
        else -> style
    }
}

@JsExport
fun addExampleShapes(): Unit = drawing.addExamples()

@JsExport
fun saveDrawing(): String = drawing.save()

/** Adds the shapes of a GeoJSON text. Returns what went wrong, or an empty text. */
@JsExport
fun openDrawing(text: String): String = drawing.open(text)
