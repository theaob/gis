package aob.gis.map

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.round
import kotlin.math.sin

/**
 * A picture, a text or a few lines at a place on the earth, that keep their size on the screen: the symbols of a
 * chart, for example. See [ShapeLayer.marks]. Sizes are in pixels, times [ShapeLayer.pixelScale].
 */
public sealed class Mark {
    public abstract val longitude: Double
    public abstract val latitude: Double

    /** True if it turns with the map, so that 0 degrees is always north. Otherwise 0 is up on the screen. */
    public open val isTurnedWithMap: Boolean get() = false

    internal var unitsX = 0
    internal var unitsY = 0

    /** A place north of it, for the direction on the screen. */
    internal var northX = 0
    internal var northY = 0

    /** False if the projection can't show the place. */
    internal var isPlaced = false
}

/**
 * A picture whose centre lies at the place.
 *
 * @param key names the picture. One that the map already has is not drawn again, and it never changes.
 * @param angle degrees clockwise.
 * @param draw makes the picture in pixels of the screen, for the given [ShapeLayer.pixelScale].
 */
public class PictureMark(
    override val longitude: Double,
    override val latitude: Double,
    public val key: String,
    public val angle: Double = 0.0,
    override val isTurnedWithMap: Boolean = false,
    public val draw: (pixelScale: Float) -> IconImage,
) : Mark()

/**
 * A line of text. It needs a layer with a font.
 *
 * @param offsetX pixels to the right, from the place to where the text starts.
 * @param offsetY pixels down, from the place to the middle of the capital letters.
 * @param align what of the text lies at the start: 0 its left end, 0.5 its middle, 1 its right end.
 * @param lowered is written after the text and a little lower, as the decimals of depths on charts.
 * @param haloRgb the colour of an edge around the letters, or null for none.
 */
public class TextMark(
    override val longitude: Double,
    override val latitude: Double,
    public val text: String,
    public val rgb: Int,
    public val offsetX: Float = 0f,
    public val offsetY: Float = 0f,
    public val align: Float = 0.5f,
    public val lowered: String = "",
    public val haloRgb: Int? = null,
) : Mark()

/**
 * Straight lines from point to point.
 *
 * @param points `x, y` pairs in pixels right and down from the place.
 */
public class LineMark(
    override val longitude: Double,
    override val latitude: Double,
    public val points: FloatArray,
    public val rgb: Int,
    public val width: Float = 1f,
    override val isTurnedWithMap: Boolean = false,
) : Mark()

/** Turns the marks of a [ShapeLayer] into rectangles, which [addQuad] takes like [ShapeLayer.quads]. */
internal class MarkPainter(private val scene: MapScene, private val font: LabelFont?, private val glyphs: GlyphCache?) {
    /** Gets the point to turn around, right and up from the middle of the screen, the direction, and the rectangle. */
    fun interface Target {
        fun add(x: Float, y: Float, alongX: Float, alongY: Float, left: Float, bottom: Float, width: Float, height: Float, icon: Int, color: Int)
    }

    fun paint(marks: List<Mark>, place: ScreenPlacement, scale: Float, pictures: HashMap<String, Int>, target: Target) {
        val halfWidth = scene.view.width / 2f
        val halfHeight = scene.view.height / 2f
        for (mark in marks) {
            if (!mark.isPlaced || !place.locatePoint(mark.unitsX, mark.unitsY)) continue
            val x = place.x
            val y = place.y
            val reach = if (mark is LineMark) LINE_REACH * scale else REACH * scale
            if (x < -reach || y < -reach || x > 2 * halfWidth + reach || y > 2 * halfHeight + reach) continue
            var alongX = 1f
            var alongY = 0f
            if (mark.isTurnedWithMap && place.locatePoint(mark.northX, mark.northY)) {
                val length = hypot(place.x - x, place.y - y)
                if (length > 0f && length < MAX_STEP) {
                    // Right of north, with y down.
                    alongX = -(place.y - y) / length
                    alongY = (place.x - x) / length
                }
            }
            when (mark) {
                is PictureMark -> {
                    val icon = pictures.getOrPut(mark.key) { scene.icons.add(mark.draw(scale)) }
                    val cos = cos(mark.angle * PI / 180).toFloat()
                    val sin = sin(mark.angle * PI / 180).toFloat()
                    val width = scene.icons.width(icon).toFloat()
                    val height = scene.icons.height(icon).toFloat()
                    val isLevel = mark.angle == 0.0 && alongY == 0f
                    var left = -scene.icons.centerX(icon)
                    var bottom = scene.icons.centerY(icon) - height
                    if (isLevel) {
                        // Pictures are sharp only on whole pixels.
                        left = round(x + left) - x
                        bottom = y - round(y - bottom)
                    }
                    target.add(
                        x - halfWidth, halfHeight - y, alongX * cos - alongY * sin, alongY * cos + alongX * sin,
                        left, bottom, width, height, icon, -1,
                    )
                }
                is TextMark -> paintText(mark, x, y, scale, target)
                is LineMark -> paintLines(mark, x, y, alongX, alongY, scale, target)
            }
        }
    }

    private fun paintLines(mark: LineMark, x: Float, y: Float, alongX: Float, alongY: Float, scale: Float, target: Target) {
        val color = ShapeTessellator.toColor(mark.rgb, 1f)
        val points = mark.points
        val width = mark.width * scale
        for (i in 0 until points.size / 2 - 1) {
            val fromX = points[2 * i] * scale
            val fromY = points[2 * i + 1] * scale
            val stepX = points[2 * i + 2] * scale - fromX
            val stepY = points[2 * i + 3] * scale - fromY
            val length = hypot(stepX, stepY)
            if (length == 0f) continue
            val lineX = (stepX * alongX - stepY * alongY) / length
            val lineY = (stepX * alongY + stepY * alongX) / length
            target.add(
                x + fromX * alongX - fromY * alongY - scene.view.width / 2f, scene.view.height / 2f - (y + fromX * alongY + fromY * alongX),
                lineX, lineY, 0f, -width / 2, length, width, 0, color,
            )
        }
    }

    private fun paintText(mark: TextMark, x: Float, y: Float, scale: Float, target: Target) {
        if (font == null || glyphs == null) return
        var width = 0f
        forEachCodePoint(mark.text) { width += glyphs.get(it).advance }
        forEachCodePoint(mark.lowered) { width += glyphs.get(it).advance }
        val left = round(x + mark.offsetX * scale - width * mark.align)
        val middle = font.ascent * CAPITAL_HEIGHT / 2
        val baseline = round(y + mark.offsetY * scale + middle)
        val halo = mark.haloRgb
        val color = ShapeTessellator.toColor(mark.rgb, 1f)
        val passes = if (halo == null) 0 else HALO.size / 2
        for (pass in 0..passes) {
            val isHalo = pass < passes
            var at = left + if (isHalo) HALO[2 * pass] * scale else 0f
            val line = baseline + if (isHalo) HALO[2 * pass + 1] * scale else 0f
            val rgb = if (isHalo) ShapeTessellator.toColor(halo!!, 1f) else color
            fun write(text: String, baseline: Float) = forEachCodePoint(text) {
                val glyph = glyphs.get(it)
                if (glyph.icon != 0) {
                    val height = scene.icons.height(glyph.icon).toFloat()
                    target.add(
                        round(at) - scene.icons.centerX(glyph.icon) - scene.view.width / 2f,
                        scene.view.height / 2f - baseline + scene.icons.centerY(glyph.icon) - height,
                        1f, 0f, 0f, 0f, scene.icons.width(glyph.icon).toFloat(), height, glyph.icon, rgb,
                    )
                }
                at += glyph.advance
            }
            write(mark.text, line)
            write(mark.lowered, line + round(font.ascent * LOWERED))
        }
    }

    private companion object {
        /** Pixels that a picture or a text can reach from its place, and lines, such as those of a lighthouse. */
        const val REACH = 150f
        const val LINE_REACH = 120f
        const val MAX_STEP = 2000f
        const val CAPITAL_HEIGHT = 0.75f
        const val LOWERED = 0.35f

        /** Where the edge of a letter is drawn, right and down of it. */
        val HALO = floatArrayOf(-1f, 0f, 1f, 0f, 0f, -1f, 0f, 1f)
    }
}
