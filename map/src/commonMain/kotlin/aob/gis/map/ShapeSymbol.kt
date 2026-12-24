package aob.gis.map

import aob.gis.geometry.Bounds

/** The kind of [ShapeForm] that a [ShapeSymbol] is made for. */
public enum class SymbolSketch { LINE, AREA, CORRIDOR, RECTANGLE, CIRCLE, ELLIPSE, SECTOR }

/**
 * Draws a [Shape] in another way than as a plain outline, for example as a front line with its
 * teeth. The shape keeps its form, so it is selected, moved and changed like any other.
 *
 * Teeth, arrowheads and texts keep their size on the screen, so the layer asks for a new drawing
 * when the zoom changes. Two symbols that draw the same should be equal.
 */
public interface ShapeSymbol {
    /** The forms that it can draw. */
    public val sketch: SymbolSketch

    /** For lines and areas, the fewest points that it can be drawn with. */
    public val minPoints: Int get() = if (sketch == SymbolSketch.AREA) 3 else 2

    /** For lines and areas, the most points that it can have. */
    public val maxPoints: Int get() = Int.MAX_VALUE

    /** Names and values from which the app can make the symbol again, to save it in a file. */
    public val properties: Map<String, String> get() = emptyMap()

    /**
     * Draws the symbol on a flat sheet of pixels.
     *
     * @param clip the part that can be seen, with a wide margin, or null if all of it matters. What
     * is outside may be left out.
     * @param pixelScale how many pixels of the screen make one of the plane. Only pictures need it.
     * @return null if it cannot be drawn. The layer draws the plain outline then.
     */
    public fun draw(form: ShapeForm, style: ShapeStyle, plane: LocalPlane, clip: Bounds?, pixelScale: Float): SymbolDrawing?
}

/** What a [ShapeSymbol] has drawn, from bottom to top. All places are `x, y` on the [LocalPlane]. */
public class SymbolDrawing(
    public val paths: List<SymbolPath>,
    public val texts: List<SymbolText> = emptyList(),
    public val pictures: List<SymbolPicture> = emptyList(),
)

/** A line, or an area if [isClosed]. Only an area has a filled inside. */
public class SymbolPath(public val points: DoubleArray, public val isClosed: Boolean, public val style: ShapeStyle)

/**
 * A line of text. It keeps its size when the map is zoomed.
 *
 * @param x the place on the map that the text belongs to.
 * @param offsetX pixels from there to where the text starts, on its baseline.
 * @param angle degrees clockwise. A text that would be upside down on the screen is turned round.
 * @param align what of the text lies at the start: 0 its left end, 0.5 its middle, 1 its right end.
 * @param isUpright keeps the text level on the screen, however the map is turned.
 */
public class SymbolText(
    public val text: String,
    public val x: Double,
    public val y: Double,
    public val offsetX: Double = 0.0,
    public val offsetY: Double = 0.0,
    public val angle: Double = 0.0,
    public val align: Float = 0.5f,
    public val isUpright: Boolean = false,
    public val rgb: Int = 0xFFFFFF,
)

/**
 * A small picture around a place.
 *
 * @param key names the picture. One that the map already has is not loaded again.
 * @param width size in pixels of the plane, whatever the size of the image.
 * @param load hands over the image, at once or later on the thread that draws.
 */
public class SymbolPicture(
    public val key: String,
    public val x: Double,
    public val y: Double,
    public val width: Float,
    public val height: Float,
    public val angle: Double = 0.0,
    public val load: (onReady: (IconImage) -> Unit) -> Unit,
)
