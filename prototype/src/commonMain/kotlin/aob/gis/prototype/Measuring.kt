package aob.gis.prototype

import aob.gis.drawing.DrawingTool
import aob.gis.drawing.MeasureTool
import aob.gis.drawing.MeasureUnits
import aob.gis.map.LabelFont
import aob.gis.map.MapScene

/** Measures distances, bearings and areas on the map of the demo. */
class Measuring(scene: MapScene, font: LabelFont?, pixelRatio: Float) : MapTool {
    val tool = MeasureTool(scene, font, pixelRatio).also { it.layer.name = "Measurements" }
    val editor get() = tool.editor

    override var isActive = false
        private set

    /** Distance or area, whichever was used last. */
    private var lastMode = DrawingTool.LINE

    /** Finished measurements stay on the map after the tool ends. */
    override fun activate(on: Boolean) {
        isActive = on
        if (on) {
            // Nobody wants to measure with lines they can't see.
            tool.layer.isVisible = true
            editor.tool = lastMode
        } else {
            editor.cancel()
            editor.tool = DrawingTool.SELECT
            editor.select(-1)
        }
    }

    fun choose(mode: DrawingTool) {
        require(mode in MODES) { "Measuring has no $mode" }
        if (mode != DrawingTool.SELECT) lastMode = mode
        editor.tool = mode
    }

    fun nextMode() = choose(MODES[(MODES.indexOf(editor.tool) + 1) % MODES.size])

    /** The result in one or two lines, or an empty text. */
    val result: String get() = tool.current?.let(tool::summary).orEmpty()

    override val status: String get() = when (editor.tool) {
        DrawingTool.LINE -> "measuring a distance"
        DrawingTool.POLYGON -> "measuring an area"
        else -> "changing measurements"
    }

    override fun down(x: Float, y: Float, touchRadius: Float): Boolean {
        editor.touchRadius = touchRadius
        return editor.pointerDown(x, y)
    }

    override fun move(x: Float, y: Float): Unit = editor.pointerMove(x, y)
    override fun up(x: Float, y: Float): Unit = editor.pointerUp(x, y)
    override fun cancelPointer(): Unit = editor.pointerCancel()

    override fun secondClick(x: Float, y: Float): Boolean = editor.secondClick(x, y)

    override fun removePoint(x: Float, y: Float) {
        editor.removePointAt(x, y)
    }

    override fun key(key: ToolKey): Boolean {
        when (key) {
            ToolKey.FINISH -> editor.finish()
            ToolKey.CANCEL -> return editor.cancel()
            ToolKey.REMOVE -> editor.remove(editor.selected)
            ToolKey.UNDO -> editor.undo()
            ToolKey.REDO -> editor.redo()
        }
        return true
    }

    override fun update(): Unit = tool.update()

    /** Everything the page shows about measuring, as JSON. */
    fun describe(): String =
        """{"mode":"${editor.tool.name}","units":"${tool.units.name}","selected":${editor.selected},""" +
            """"count":${tool.layer.size},"isDrawing":${editor.isDrawing},"canUndo":${editor.canUndo},""" +
            """"canRedo":${editor.canRedo},"result":"${result.replace("\n", "\\n")}"}"""

    companion object {
        val MODES = listOf(DrawingTool.LINE, DrawingTool.POLYGON, DrawingTool.SELECT)
        val UNITS = listOf(
            MeasureUnits.METRIC to "Metres, kilometres",
            MeasureUnits.NAUTICAL to "Nautical miles",
            MeasureUnits.IMPERIAL to "Feet, miles",
        )
    }
}
