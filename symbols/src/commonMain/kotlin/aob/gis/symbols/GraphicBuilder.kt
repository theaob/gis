package aob.gis.symbols

import aob.gis.map.FillPattern
import aob.gis.map.LineDash
import aob.gis.map.ShapeStyle
import aob.gis.map.SymbolDrawing
import aob.gis.map.SymbolPath
import aob.gis.map.SymbolPicture
import aob.gis.map.SymbolText

/** Collects what a library has drawn. Both libraries draw the same, so everything they share is here. */
internal class GraphicBuilder(private val request: GraphicRequest, private val type: GraphicType) {
    private val paths = ArrayList<SymbolPath>()
    private val texts = ArrayList<SymbolText>()
    private val pictures = ArrayList<SymbolPicture>()

    /**
     * @param line colour as `0xAARRGGBB`, or null if there is no line.
     * @param fill the same for the inside.
     */
    fun addShape(line: Int?, fill: Int?, width: Double, isDashed: Boolean, isHatched: Boolean, polylines: List<DoubleArray>) {
        for (points in polylines) {
            if (points.size < 4) continue
            val last = points.size - 2
            val isClosed = points.size >= 8 && points[0] == points[last] && points[1] == points[last + 1]
            val fillOpacity = if (fill == null) 0f else (fill ushr 24) / 255f * request.style.lineOpacity
            if (points.size >= 6 && (isHatched || fillOpacity > 0f)) {
                if (fillOpacity > 0f) {
                    val style = ShapeStyle(fillRgb = fill!! and 0xFFFFFF, fillOpacity = fillOpacity, lineWidth = 0f)
                    paths += SymbolPath(points, true, style)
                }
                if (isHatched) {
                    val rgb = if (type.entity in CONTAMINATED) YELLOW else (line ?: request.style.lineRgb) and 0xFFFFFF
                    val style = ShapeStyle(
                        fillRgb = rgb, fillOpacity = 0.7f * request.style.lineOpacity, fillPattern = FillPattern.DIAGONAL, lineWidth = 0f,
                    )
                    paths += SymbolPath(points, true, style)
                }
            }
            if (line == null || width <= 0 || line ushr 24 == 0) continue
            val style = ShapeStyle(
                lineRgb = line and 0xFFFFFF, lineOpacity = request.style.lineOpacity, lineWidth = width.toFloat(),
                dash = if (isDashed) LineDash.DASHED else LineDash.SOLID, fillOpacity = 0f,
            )
            paths += SymbolPath(if (isClosed) points.copyOf(last) else points, isClosed, style)
        }
    }

    /** @param justify 0 if the text begins at its place, 1 if its middle is there, and 2 if it ends there. */
    fun addText(
        text: String, x: Double, y: Double, offsetX: Double, offsetY: Double, angle: Double, justify: Int, color: Int?,
    ) {
        val shown = text.trim()
        // Without a value, only the heading of an amplifier is left.
        if (shown.isEmpty() || shown.endsWith(':')) return
        texts += SymbolText(
            shown, x, y, offsetX, offsetY, angle, justify / 2f, isUpright = type.isArea && angle == 0.0,
            rgb = (color ?: request.style.lineRgb) and 0xFFFFFF,
        )
    }

    fun addPicture(picture: SymbolPicture) {
        pictures += picture
    }

    /** Names a picture by all that it depends on. */
    fun pictureKey(width: Double, height: Double): String =
        "${request.code} ${request.style.lineRgb} ${request.style.lineWidth} ${request.texts[Amplifier.UNIQUE_DESIGNATION]} $width $height ${request.pixelScale}"

    fun build(): SymbolDrawing? = if (paths.isEmpty()) null else SymbolDrawing(paths, texts, pictures)

    companion object {
        const val YELLOW = 0xFFFF00
        val CONTAMINATED = setOf("271700", "271800", "271900", "272000", "271701", "271801", "272001")

        /** Makes the list of types from what a library knows about each. */
        fun type(
            standard: SymbolStandard, entity: String, name: String, path: String, geometry: String,
            rule: Int, least: Int, most: Int, amplifiers: List<String>,
        ) = GraphicType(
            standard, entity, name.trim(), path.split('/').map { it.trim() }.filter { it.isNotEmpty() }, geometry.equals("area", ignoreCase = true),
            Amplifier.entries.filter { it.key in amplifiers }.toSet(), "B_ECHELON" in amplifiers, rule, least, most,
        )
    }
}

/** The lines and areas of each standard. A standard is only read when somebody asks for it. */
internal class GraphicTypes(private val read: (SymbolStandard) -> List<GraphicType>) {
    private val lists = HashMap<SymbolStandard, List<GraphicType>>()
    private val byEntity = HashMap<SymbolStandard, Map<String, GraphicType>>()

    fun of(standard: SymbolStandard): List<GraphicType> = lists.getOrPut(standard) { read(standard) }

    fun find(code: SymbolCode): GraphicType? {
        if (code.symbolSet != SymbolSet.CONTROL_MEASURE) return null
        // Later versions are looked up in the standard that they come from.
        val standard = code.standard ?: SymbolStandard.MIL_STD_2525D
        return byEntity.getOrPut(standard) { of(standard).associateBy { it.entity } }[code.entity]
    }
}
