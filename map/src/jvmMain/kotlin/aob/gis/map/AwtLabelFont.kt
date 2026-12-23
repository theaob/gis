package aob.gis.map

import java.awt.Color
import java.awt.Font
import java.awt.RenderingHints
import java.awt.image.BufferedImage
import kotlin.math.ceil
import kotlin.math.floor

/** Letters from a Java [Font], whose size is in pixels. It needs no window. */
public class AwtLabelFont(private val font: Font) : LabelFont {
    private val graphics = BufferedImage(1, 1, BufferedImage.TYPE_INT_ARGB).createGraphics().also(::setUp)
    private val metrics = graphics.getFontMetrics(font)

    override val lineHeight: Float = metrics.height.toFloat()
    override val ascent: Float = metrics.ascent.toFloat()

    override fun draw(codePoint: Int): Glyph {
        val vector = font.createGlyphVector(graphics.fontRenderContext, Character.toChars(codePoint))
        val advance = vector.logicalBounds.width.toFloat()
        val bounds = vector.visualBounds
        if (bounds.isEmpty) return Glyph(null, advance)
        // One pixel more on each side leaves room for smooth edges.
        val left = floor(bounds.minX).toInt() - 1
        val top = floor(bounds.minY).toInt() - 1
        val width = ceil(bounds.maxX).toInt() + 1 - left
        val height = ceil(bounds.maxY).toInt() + 1 - top
        val image = BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB)
        image.createGraphics().apply {
            setUp(this)
            color = Color.WHITE
            drawGlyphVector(vector, -left.toFloat(), -top.toFloat())
            dispose()
        }
        val pixels = image.getRGB(0, 0, width, height, null, 0, width)
        return Glyph(IconImage(width, height, pixels, -left.toFloat(), -top.toFloat()), advance)
    }

    private fun setUp(graphics: java.awt.Graphics2D) {
        graphics.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON)
        graphics.setRenderingHint(RenderingHints.KEY_FRACTIONALMETRICS, RenderingHints.VALUE_FRACTIONALMETRICS_ON)
        graphics.font = font
    }
}
