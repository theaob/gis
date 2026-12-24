package aob.gis.prototype

import aob.gis.drawing.DrawingTool
import aob.gis.drawing.ShapeEditor
import aob.gis.drawing.ShapeJson
import aob.gis.formats.FormatException
import aob.gis.map.CorridorForm
import aob.gis.map.EllipseForm
import aob.gis.map.FillPattern
import aob.gis.map.LabelFont
import aob.gis.map.LineDash
import aob.gis.map.LineForm
import aob.gis.map.MapScene
import aob.gis.map.PointForm
import aob.gis.map.PolygonForm
import aob.gis.map.RectangleForm
import aob.gis.map.SectorForm
import aob.gis.map.Shape
import aob.gis.map.ShapeLayer
import aob.gis.map.ShapeStyle

/** The shapes of the demo, and the tools to draw them. */
class Drawing(private val scene: MapScene, font: LabelFont?, pixelRatio: Float) : MapTool {
    /** Above the items, because 100,000 of them would hide it. */
    val layer = ShapeLayer(font, aboveItems = true).also {
        it.name = "Drawings"
        it.pixelScale = pixelRatio
        scene.addShapes(it)
    }
    val editor = ShapeEditor(scene, layer)

    /** Goes up when the page has to show something new. */
    var version = 0
        private set

    override var isActive = false
        private set

    private var lastScale = 0.0

    init {
        editor.onChange = { version++ }
    }

    override fun activate(on: Boolean) {
        isActive = on
        if (on) {
            // Nobody wants to draw what they can't see.
            layer.isVisible = true
            return
        }
        editor.tool = DrawingTool.SELECT
        editor.select(-1)
    }

    override val status: String get() = "drawing: ${editor.tool.name.lowercase().replace('_', ' ')}"

    override fun down(x: Float, y: Float, touchRadius: Float): Boolean {
        editor.touchRadius = touchRadius
        return editor.pointerDown(x, y)
    }

    override fun move(x: Float, y: Float): Unit = editor.pointerMove(x, y)
    override fun up(x: Float, y: Float): Unit = editor.pointerUp(x, y)
    override fun cancelPointer(): Unit = editor.pointerCancel()

    override fun secondClick(x: Float, y: Float) {
        editor.removePointAt(x, y)
    }

    override fun key(key: ToolKey): Boolean {
        when (key) {
            ToolKey.FINISH -> editor.finish()
            // First the unfinished shape, then the tool, then drawing itself.
            ToolKey.CANCEL -> when {
                editor.isDrawing -> editor.cancel()
                editor.tool != DrawingTool.SELECT -> editor.tool = DrawingTool.SELECT
                else -> return false
            }
            ToolKey.REMOVE -> editor.remove(editor.selected)
            ToolKey.UNDO -> editor.undo()
            ToolKey.REDO -> editor.redo()
        }
        return true
    }

    fun nextTool() {
        editor.tool = DrawingTool.entries[(editor.tool.ordinal + 1) % DrawingTool.entries.size]
    }

    val selectedShape: Shape? get() = layer[editor.selected]

    /** The look of the selected shape, or of the next one. */
    val style: ShapeStyle get() = selectedShape?.style ?: editor.style

    fun changeStyle(change: (ShapeStyle) -> ShapeStyle) {
        editor.style = change(editor.style)
        val shape = selectedShape ?: return
        editor.change(editor.selected, shape.copy(style = change(shape.style)))
    }

    fun changeText(text: String) {
        val shape = selectedShape ?: return
        editor.change(editor.selected, shape.copy(text = text))
    }

    /** Some handles depend on the zoom. */
    override fun update() {
        if (scene.view.metresPerPixel == lastScale) return
        lastScale = scene.view.metresPerPixel
        editor.refresh()
    }

    fun save(): String = ShapeJson.write(layer.ids.map { checkNotNull(layer[it]) })

    /** Adds the shapes of a GeoJSON file. Returns what went wrong, or an empty text. */
    fun open(text: String): String = try {
        for (shape in ShapeJson.read(text)) editor.add(shape)
        ""
    } catch (problem: FormatException) {
        problem.message.orEmpty()
    }

    /** One of everything, around the Aegean. The places mean nothing. */
    fun addExamples() {
        val examples = listOf(
            Shape(
                PolygonForm(
                    listOf(
                        doubleArrayOf(24.0, 39.0, 26.2, 39.4, 26.6, 38.2, 25.4, 37.4, 23.9, 37.9),
                        doubleArrayOf(24.9, 38.7, 25.6, 38.7, 25.6, 38.2, 24.9, 38.2),
                    ),
                ),
                ShapeStyle(0xFF6B5E, fillOpacity = 0.75f, fillPattern = FillPattern.DIAGONAL), "No-go area",
            ),
            Shape(SectorForm(32.86, 39.93, 40_000.0, 260_000.0, 20.0, 95.0), ShapeStyle(0xFFD166, fillOpacity = 0.22f), "Sensor sector"),
            Shape(EllipseForm(30.7, 36.9, 120_000.0), ShapeStyle(0x80E0FF, dash = LineDash.DASHED, fillOpacity = 0.15f), "Range 120 km"),
            Shape(
                CorridorForm(doubleArrayOf(28.8, 41.0, 31.0, 41.9, 33.5, 41.6, 36.3, 41.3), 45_000.0),
                ShapeStyle(0x9BE58A, fillOpacity = 0.2f), "Air corridor",
            ),
            Shape(RectangleForm(35.0, 34.9, 280_000.0, 150_000.0, 25.0), ShapeStyle(0xC9A2FF, fillOpacity = 0.6f, fillPattern = FillPattern.DOTS), "Exercise box"),
            Shape(EllipseForm(27.6, 35.4, 170_000.0, 70_000.0, 60.0), ShapeStyle(0xFFFFFF, dash = LineDash.DOTTED, fillOpacity = 0.12f), "Search area"),
            Shape(
                LineForm(doubleArrayOf(26.3, 40.0, 28.3, 39.2, 29.6, 39.7, 31.6, 38.7)),
                ShapeStyle(0xFF9F43, lineWidth = 5f, endArrow = true), "Route",
            ),
            Shape(PointForm(29.0, 41.0), ShapeStyle(0xFFD166, lineWidth = 11f), "Checkpoint"),
        )
        for (shape in examples) editor.add(shape)
        editor.select(-1)
        scene.view.lookAt(28.4, 38.2, 2000.0 / layer.pixelScale)
    }

    /** Everything the page shows about drawing, as JSON. */
    fun describe(): String {
        val style = style
        return """{"tool":"${editor.tool.name}","selected":${editor.selected},"count":${layer.size},""" +
            """"canUndo":${editor.canUndo},"canRedo":${editor.canRedo},"isDrawing":${editor.isDrawing},""" +
            """"isArea":${selectedShape?.form?.isArea ?: true},""" +
            """"line":"${hex(style.lineRgb)}","width":${style.lineWidth},"dash":"${style.dash.name}",""" +
            """"fill":"${hex(style.fillRgb)}","opacity":${style.fillOpacity},"pattern":"${style.fillPattern.name}"}"""
    }

    private fun hex(rgb: Int) = "#" + rgb.toString(16).padStart(6, '0')
}
