package aob.gis.map

/** How the outline of a shape is drawn. */
public enum class LineDash { SOLID, DASHED, DOTTED, DASH_DOT }

/** How the inside of a shape is drawn. A pattern leaves the map visible between its lines. */
public enum class FillPattern { SOLID, DIAGONAL, BACK_DIAGONAL, CROSS, HORIZONTAL, VERTICAL, GRID, DOTS }

/**
 * The look of a [Shape]. Sizes are in pixels, times [ShapeLayer.pixelScale].
 *
 * @param lineRgb colour of the outline as `0xRRGGBB`, also used for arrowheads and points.
 * @param lineWidth 0 leaves the outline out.
 * @param fillOpacity 0 leaves the inside empty.
 */
public data class ShapeStyle(
    public val lineRgb: Int = 0x80E0FF,
    public val lineOpacity: Float = 1f,
    public val lineWidth: Float = 2.5f,
    public val dash: LineDash = LineDash.SOLID,
    public val startArrow: Boolean = false,
    public val endArrow: Boolean = false,
    public val fillRgb: Int = lineRgb,
    public val fillOpacity: Float = 0.25f,
    public val fillPattern: FillPattern = FillPattern.SOLID,
    public val textRgb: Int = 0xFFFFFF,
)

/**
 * One drawn shape: where it is, how it looks, and a text at its middle. It never changes. To change
 * a shape on the map, give [ShapeLayer.set] a new one, for example made with [copy].
 *
 * @param text lines are separated by `\n`. It needs a layer with a font.
 * @param greatCircle draws edges between points as the shortest way over the earth. Otherwise
 * longitude and latitude change evenly along an edge, as in GeoJSON.
 * @param symbol draws the shape instead of its plain outline, such as a military line or area. It
 * brings its own texts, so [text] is not shown.
 */
public data class Shape(
    public val form: ShapeForm,
    public val style: ShapeStyle = ShapeStyle(),
    public val text: String = "",
    public val greatCircle: Boolean = false,
    public val symbol: ShapeSymbol? = null,
)
