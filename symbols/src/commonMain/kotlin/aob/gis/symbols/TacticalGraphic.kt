package aob.gis.symbols

import aob.gis.geometry.Bounds
import aob.gis.map.CorridorForm
import aob.gis.map.EllipseForm
import aob.gis.map.LineForm
import aob.gis.map.LocalPlane
import aob.gis.map.PointForm
import aob.gis.map.PolygonForm
import aob.gis.map.RectangleForm
import aob.gis.map.SectorForm
import aob.gis.map.ShapeForm
import aob.gis.map.ShapeStyle
import aob.gis.map.ShapeSymbol
import aob.gis.map.SymbolDrawing
import aob.gis.map.SymbolSketch
import aob.gis.projection.Geodesic
import aob.gis.text.toNumberOrNull

/**
 * Draws a [aob.gis.map.Shape] as a line or an area of MIL-STD-2525D or APP-6D. Give it to the shape as its
 * symbol:
 *
 * ```
 * val type = source.graphicTypes().first { it.name == "Phase Line" }
 * val symbol = TacticalGraphic(type.code(Identity.FRIEND), mapOf(Amplifier.UNIQUE_DESIGNATION to "IRON"), source)
 * layer.add(Shape(LineForm(points), ShapeStyle(0x80E0FF), symbol = symbol))
 * ```
 *
 * Widths, radii and directions come from the form of the shape. The colours and the line width come
 * from its style, except for obstacles, which are green in the standard.
 *
 * @param amplifiers texts on the graphic. [Amplifier.ALTITUDE_OR_DEPTH] is one or more numbers with
 * commas between them, in metres. They are shown in feet.
 * @throws IllegalArgumentException if [source] has no such line or area.
 */
public class TacticalGraphic(
    public val code: SymbolCode,
    amplifiers: Map<Amplifier, String> = emptyMap(),
    private val source: GraphicSource,
) : ShapeSymbol {
    public val type: GraphicType = requireNotNull(source.graphicType(code)) { "Symbol $code is not a line or an area" }

    /** Without the empty ones. */
    public val amplifiers: Map<Amplifier, String> = amplifiers.filterValues { it.isNotBlank() }

    override val sketch: SymbolSketch get() = type.sketch
    override val minPoints: Int get() = type.minPoints
    override val maxPoints: Int get() = type.maxPoints

    override val properties: Map<String, String>
        get() = mapOf(CODE to code.digits) + amplifiers.entries.associate { it.key.name to it.value }

    /** The same graphic for another side, planned instead of present, or with other texts. */
    public fun copy(code: SymbolCode = this.code, amplifiers: Map<Amplifier, String> = this.amplifiers): TacticalGraphic =
        TacticalGraphic(code, amplifiers, source)

    override fun draw(
        form: ShapeForm, style: ShapeStyle, plane: LocalPlane, clip: Bounds?, pixelScale: Float,
    ): SymbolDrawing? {
        var distances = NONE
        var azimuths = NONE
        val points = when (form) {
            is PointForm -> return null
            is LineForm -> form.points
            is PolygonForm -> form.rings()[0]
            is CorridorForm -> {
                distances = doubleArrayOf(form.width)
                form.points
            }
            is EllipseForm -> {
                distances = if (sketch == SymbolSketch.CIRCLE) doubleArrayOf(form.radiusX) else doubleArrayOf(form.radiusX, form.radiusY)
                // The libraries turn an ellipse against the clock.
                azimuths = doubleArrayOf((-form.rotation).mod(360.0))
                doubleArrayOf(form.longitude, form.latitude)
            }
            is RectangleForm -> rectangle(form).also {
                // The artillery measures the direction of a target in mils.
                val unit = if (type.rule == GraphicType.RECTANGULAR2) 6400.0 / 360 else 1.0
                if (it.size == 2) azimuths = doubleArrayOf(form.rotation.mod(360.0) * unit)
                distances = if (it.size == 2) doubleArrayOf(form.height, form.width) else doubleArrayOf(form.width)
            }
            is SectorForm -> {
                distances = doubleArrayOf(form.innerRadius, form.outerRadius)
                azimuths = doubleArrayOf(form.startBearing.mod(360.0), (form.startBearing + form.sweep).mod(360.0))
                doubleArrayOf(form.longitude, form.latitude)
            }
        }
        if (sketch == SymbolSketch.LINE || sketch == SymbolSketch.AREA) {
            val count = points.size / 2
            if (count < minPoints || count > maxPoints) return null
        }
        val texts = amplifiers.toMutableMap()
        val altitudes = texts.remove(Amplifier.ALTITUDE_OR_DEPTH).orEmpty().split(',').mapNotNull { it.toNumberOrNull() }
        if (code.identity == Identity.HOSTILE && Amplifier.HOSTILE in type.amplifiers && Amplifier.HOSTILE !in texts) {
            texts[Amplifier.HOSTILE] = "ENY"
        }
        return source.draw(
            GraphicRequest(
                code, points, texts, distances, azimuths, altitudes.toDoubleArray(), style, plane,
                clip.takeIf { type.isRepeating }, pixelScale,
            ),
        )
    }

    /** The centre, or for most of them the middle of the lower and the upper side. */
    private fun rectangle(form: RectangleForm): DoubleArray {
        if (type.rule == GraphicType.RECTANGULAR2 || type.rule == GraphicType.POINT17) return form.center
        val result = DoubleArray(4)
        Geodesic.destination(form.longitude, form.latitude, form.rotation + 180, form.height / 2, result, 0)
        Geodesic.destination(form.longitude, form.latitude, form.rotation, form.height / 2, result, 1)
        return result
    }

    override fun equals(other: Any?): Boolean =
        other is TacticalGraphic && other.code == code && other.amplifiers == amplifiers && other.source === source

    override fun hashCode(): Int = 31 * code.hashCode() + amplifiers.hashCode()
    override fun toString(): String = "$type $code"

    public companion object {
        /** The name of the [code] in [properties]. */
        public const val CODE: String = "sidc"
        private val NONE = DoubleArray(0)

        /** Makes a graphic again from its [properties], or null if they are something else. */
        public fun of(properties: Map<String, String>, source: GraphicSource): TacticalGraphic? {
            val code = properties[CODE]?.let(SymbolCode::parseOrNull) ?: return null
            if (source.graphicType(code) == null) return null
            val amplifiers = HashMap<Amplifier, String>()
            for (amplifier in Amplifier.entries) properties[amplifier.name]?.let { amplifiers[amplifier] = it }
            return TacticalGraphic(code, amplifiers, source)
        }
    }
}
