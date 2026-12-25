package aob.gis.prototype

import aob.gis.drawing.DrawingTool
import aob.gis.drawing.ShapeEditor
import aob.gis.drawing.ShapeJson
import aob.gis.formats.FormatException
import aob.gis.map.CorridorForm
import aob.gis.map.EllipseForm
import aob.gis.map.LabelFont
import aob.gis.map.LineForm
import aob.gis.map.MapScene
import aob.gis.map.PolygonForm
import aob.gis.map.RectangleForm
import aob.gis.map.SectorForm
import aob.gis.map.Shape
import aob.gis.map.ShapeForm
import aob.gis.map.ShapeLayer
import aob.gis.map.ShapeStyle
import aob.gis.symbols.Amplifier
import aob.gis.symbols.GraphicSource
import aob.gis.symbols.GraphicType
import aob.gis.symbols.Identity
import aob.gis.symbols.Size
import aob.gis.symbols.Status
import aob.gis.symbols.SymbolStandard
import aob.gis.symbols.TacticalGraphic

/** The tactical graphics of the demo: lines and areas of MIL-STD-2525D or APP-6D, and what is needed to draw them. */
class Tactical(private val scene: MapScene, font: LabelFont?, pixelRatio: Float) : MapTool {
    val layer = ShapeLayer(font, aboveItems = true).also {
        it.name = "Tactical graphics"
        it.pixelScale = pixelRatio
        scene.addShapes(it)
    }
    val editor = ShapeEditor(scene, layer)

    /** Draws the graphics. Without it there is nothing to choose from. */
    var source: GraphicSource? = null
        set(value) {
            field = value
            version++
        }

    /** The standard of new graphics. */
    var standard = SymbolStandard.MIL_STD_2525D
        set(value) {
            if (field == value) return
            field = value
            // What was chosen may not exist in the other standard.
            if (editor.symbol != null) editor.tool = DrawingTool.SELECT
            version++
        }

    /** Goes up when the panel has to show something new. */
    var version = 0
        private set

    override var isActive = false
        private set

    // What new graphics get.
    private var side = Side.FRIEND
    private var isPlanned = false
    private var size = Size.BATTALION

    private var lastScale = 0.0

    init {
        editor.onChange = { version++ }
    }

    val types: List<GraphicType> get() = source?.graphicTypes(standard).orEmpty()

    /** The graphic that is selected or being drawn, or null. */
    val current: TacticalGraphic?
        get() = (selectedShape?.symbol ?: editor.symbol) as? TacticalGraphic

    private val selectedShape: Shape? get() = layer[editor.selected]

    val currentSide: Side get() = current?.let { graphic -> Side.entries.find { it.identity == graphic.code.identity } } ?: side
    val currentIsPlanned: Boolean get() = current?.let { it.code.digits[6] == '1' } ?: isPlanned
    val currentSize: Size get() = current?.let { graphic -> SIZES.find { graphic.code.with(it) == graphic.code } } ?: size

    /** Starts to draw a graphic. */
    fun choose(type: GraphicType) {
        val source = source ?: return
        editor.select(-1)
        // An unfinished one of the same kind would keep its points.
        editor.tool = DrawingTool.SELECT
        val status = if (isPlanned) Status.PLANNED else Status.PRESENT
        editor.style = styleOf(side)
        editor.symbol = TacticalGraphic(type.code(side.identity, status, if (type.hasSize) size else Size.NONE), source = source)
        version++
    }

    fun changeSide(next: Side) {
        side = next
        change({ it.copy(code = it.code.with(next.identity)) }, styleOf(next))
    }

    fun changePlanned(planned: Boolean) {
        isPlanned = planned
        change({ it.copy(code = it.code.with(if (planned) Status.PLANNED else Status.PRESENT)) })
    }

    fun changeSize(next: Size) {
        size = next
        change({ if (it.type.hasSize) it.copy(code = it.code.with(next)) else it })
    }

    fun changeText(amplifier: Amplifier, text: String) =
        change({ it.copy(amplifiers = it.amplifiers + (amplifier to text.trim())) })

    private fun change(change: (TacticalGraphic) -> TacticalGraphic, style: ShapeStyle? = null) {
        val graphic = current
        val shape = selectedShape
        if (graphic != null) {
            if (shape != null) {
                editor.change(editor.selected, shape.copy(symbol = change(graphic), style = style ?: shape.style))
            } else {
                if (style != null) editor.style = style
                editor.symbol = change(graphic)
            }
        }
        version++
    }

    /** The texts that the current graphic can have, with a name for people. */
    val fields: List<Pair<Amplifier, String>>
        get() = current?.type?.amplifiers.orEmpty().mapNotNull { amplifier -> FIELD_NAMES[amplifier]?.let { amplifier to it } }

    val hint: String
        get() = when {
            source == null -> "The symbols are not loaded yet."
            editor.symbol != null -> (editor.symbol as TacticalGraphic).type.hint
            selectedShape != null -> "Drag its points, or drag its line to move it. Right-click a point to remove it."
            else -> "Choose a graphic to draw it, or click one on the map to change it."
        }

    // ---- As a tool of the map

    override fun activate(on: Boolean) {
        isActive = on
        version++
        if (on) {
            layer.isVisible = true
            return
        }
        editor.tool = DrawingTool.SELECT
        editor.select(-1)
    }

    override val status: String
        get() = editor.symbol?.let { "drawing: ${(it as TacticalGraphic).type.name}" } ?: "tactical graphics"

    override fun down(x: Float, y: Float, touchRadius: Float): Boolean {
        editor.touchRadius = touchRadius
        return editor.pointerDown(x, y)
    }

    override fun move(x: Float, y: Float): Unit = editor.pointerMove(x, y)
    override fun up(x: Float, y: Float): Unit = editor.pointerUp(x, y)
    override fun cancelPointer(): Unit = editor.pointerCancel()

    override fun secondClick(x: Float, y: Float): Boolean = editor.secondClick(x, y).also { version++ }

    override fun removePoint(x: Float, y: Float) {
        editor.removePointAt(x, y)
        version++
    }

    override fun key(key: ToolKey): Boolean {
        when (key) {
            ToolKey.FINISH -> editor.finish()
            ToolKey.CANCEL -> if (!editor.cancel()) return false
            ToolKey.REMOVE -> editor.remove(editor.selected)
            ToolKey.UNDO -> editor.undo()
            ToolKey.REDO -> editor.redo()
        }
        version++
        return true
    }

    override fun update() {
        if (scene.view.metresPerPixel == lastScale) return
        lastScale = scene.view.metresPerPixel
        editor.refresh()
    }

    // ---- Files

    fun save(): String = ShapeJson.write(layer.ids.map { checkNotNull(layer[it]) })

    /** Adds the graphics of a GeoJSON file. Returns what went wrong, or an empty text. */
    fun open(text: String): String {
        val source = source ?: return "The symbols are not loaded yet."
        return try {
            val shapes = ShapeJson.read(text) { TacticalGraphic.of(it, source) }.filter { it.symbol != null }
            for (shape in shapes) editor.add(shape)
            if (shapes.isEmpty()) "The file has no tactical graphics." else ""
        } catch (problem: FormatException) {
            problem.message.orEmpty()
        }
    }

    /** A made-up operation in central Anatolia. The places mean nothing. */
    fun addExamples() {
        val source = source ?: return
        fun add(
            entity: String, form: ShapeForm, name: String = "", side: Side = Side.FRIEND, isPlanned: Boolean = false,
            size: Size = Size.NONE, texts: Map<Amplifier, String> = emptyMap(),
        ) {
            val type = source.graphicTypes(standard).find { it.entity == entity } ?: return
            val code = type.code(side.identity, if (isPlanned) Status.PLANNED else Status.PRESENT, size)
            val amplifiers = texts + (Amplifier.UNIQUE_DESIGNATION to name)
            editor.add(Shape(form, styleOf(side), symbol = TacticalGraphic(code, amplifiers, source)))
        }
        fun line(vararg points: Double) = LineForm(points)
        fun area(vararg points: Double) = PolygonForm(listOf(points))
        add("110100", line(32.30, 38.60, 32.82, 38.66, 33.32, 38.63, 33.75, 38.68), "1 BDE", size = Size.BRIGADE, texts = mapOf(Amplifier.UNIQUE_DESIGNATION_2 to "2 BDE"))
        add("140100", line(32.86, 39.12, 32.93, 38.95, 32.88, 38.78, 32.95, 38.62, 32.90, 38.45))
        add("140300", line(33.22, 39.12, 33.27, 38.80, 33.24, 38.50, 33.30, 38.26), "IRON")
        add("151200", area(32.45, 38.95, 32.62, 38.99, 32.74, 38.92, 32.68, 38.83, 32.48, 38.84), "4", size = Size.BATTALION)
        add("150200", area(32.32, 38.52, 32.50, 38.55, 32.55, 38.45, 32.44, 38.38, 32.31, 38.42), "BRAVO")
        add("151403", line(33.42, 38.86, 33.18, 38.88, 32.98, 38.86, 33.30, 38.92))
        add("151700", area(33.47, 38.94, 33.63, 38.95, 33.68, 38.85, 33.58, 38.78, 33.46, 38.81), "OAK", isPlanned = true)
        add("270800", area(33.05, 38.50, 33.18, 38.52, 33.20, 38.42, 33.07, 38.40))
        add("290202", line(33.42, 38.62, 33.52, 38.52, 33.50, 38.38), side = Side.HOSTILE)
        add("151203", area(33.62, 38.56, 33.76, 38.58, 33.80, 38.48, 33.70, 38.42, 33.60, 38.47), "", Side.HOSTILE, size = Size.COMPANY)
        add("240803", EllipseForm(33.62, 38.32, 6_000.0), side = Side.FRIEND, texts = mapOf(Amplifier.TARGET_NUMBER to "AB1234"))
        add("240302", RectangleForm(33.42, 39.06, 9_000.0, 15_000.0, 70.0), "", texts = mapOf(Amplifier.DATE_TIME_GROUP to "240600Z"))
        add("170100", CorridorForm(doubleArrayOf(32.22, 38.22, 32.70, 38.30, 33.15, 38.20), 5_000.0), "BLUE")
        add("242200", SectorForm(32.52, 38.70, 4_000.0, 22_000.0, 55.0, 60.0))
        add("341100", line(33.40, 38.70, 33.12, 38.68))
        editor.select(-1)
        scene.view.lookAt(33.0, 38.66, maxOf(200_000.0 / scene.view.width, 140_000.0 / scene.view.height))
    }

    /** Everything the page shows, as JSON. */
    fun describe(): String {
        val graphic = current
        val fields = fields.joinToString(",") { (amplifier, name) ->
            """{"id":"${amplifier.name}","name":${quoted(name)},"text":${quoted(graphic?.amplifiers?.get(amplifier).orEmpty())}}"""
        }
        return """{"isReady":${source != null},"entity":"${graphic?.type?.entity.orEmpty()}","name":${quoted(graphic?.type?.fullName.orEmpty())},""" +
            """"isDrawing":${editor.isDrawing},"isChoosing":${editor.symbol != null},"selected":${editor.selected},"count":${layer.size},""" +
            """"canUndo":${editor.canUndo},"canRedo":${editor.canRedo},"hint":${quoted(hint)},""" +
            """"standard":${standard.ordinal},"side":"${currentSide.name}","isPlanned":$currentIsPlanned,"size":"${currentSize.name}","hasSize":${graphic?.type?.hasSize == true},""" +
            """"fields":[$fields]}"""
    }

    /** The graphics to choose from, as JSON: group, number and name of each. */
    fun describeTypes(): String = types.joinToString(",", "[", "]") {
        """["${it.entity}",${quoted(groupOf(it))},${quoted(titleOf(it))}]"""
    }

    /** Whose graphic it is, with the colour of its frame in the standard. */
    enum class Side(val title: String, val identity: Identity, val rgb: Int) {
        FRIEND("Friend", Identity.FRIEND, 0x80E0FF),
        HOSTILE("Hostile", Identity.HOSTILE, 0xFF8080),
        NEUTRAL("Neutral", Identity.NEUTRAL, 0xAAFFAA),
        UNKNOWN("Unknown", Identity.UNKNOWN, 0xFFFF80),
    }

    companion object {
        /** The group that a graphic is in, such as "Maneuver Areas". All are in "Control Measure" above that. */
        fun groupOf(type: GraphicType): String = type.path.getOrNull(1) ?: "Other"

        /** Its name below the name of its group. */
        fun titleOf(type: GraphicType): String = (type.path.drop(2) + type.name).joinToString(": ")

        /** Sizes of units, from small to large. */
        val SIZES: List<Size> = Size.entries.filter { it > Size.NONE && it <= Size.ARMY_GROUP }

        private val FIELD_NAMES = mapOf(
            Amplifier.UNIQUE_DESIGNATION to "Name",
            Amplifier.UNIQUE_DESIGNATION_2 to "Second name",
            Amplifier.TARGET_NUMBER to "Target number",
            Amplifier.TARGET_NUMBER_EXTENSION to "Extension",
            Amplifier.DATE_TIME_GROUP to "From",
            Amplifier.DATE_TIME_GROUP_2 to "Until",
            Amplifier.ALTITUDE_OR_DEPTH to "Altitudes in m",
            Amplifier.ADDITIONAL_INFORMATION to "Information",
            Amplifier.ADDITIONAL_INFORMATION_2 to "More",
            Amplifier.QUANTITY to "Quantity",
            Amplifier.EQUIPMENT_TYPE to "Equipment",
            Amplifier.COUNTRY to "Country",
        )

        private fun styleOf(side: Side) = ShapeStyle(side.rgb, lineWidth = 2f, fillOpacity = 0f)

        private fun quoted(text: String) = buildString {
            append('"')
            for (char in text) when {
                char == '"' || char == '\\' -> append('\\').append(char)
                char < ' ' -> append("\\u").append(char.code.toString(16).padStart(4, '0'))
                else -> append(char)
            }
            append('"')
        }
    }
}
