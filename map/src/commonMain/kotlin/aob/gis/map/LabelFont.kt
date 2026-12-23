package aob.gis.map

/** One character: its picture in white, and how far the next one is. A space has no picture. */
public class Glyph(
    /** The centre of the picture is the point on the baseline where the character starts. */
    public val image: IconImage?,
    public val advance: Float,
)

/**
 * Draws characters for labels. The desktop has `AwtLabelFont` and the browser `CanvasLabelFont`.
 *
 * Characters are placed one after the other. That is right for Latin, Greek and Cyrillic letters
 * and for Chinese, Japanese and Korean, but not for scripts that join letters, such as Arabic.
 */
public interface LabelFont {
    /** Distance from one line to the next, in pixels. */
    public val lineHeight: Float

    /** Distance from the top of a line to its baseline, in pixels. */
    public val ascent: Float

    public fun draw(codePoint: Int): Glyph
}

/** Characters that are already in the atlas. */
internal class GlyphCache(private val font: LabelFont, private val icons: IconAtlas) {
    /** @property icon 0 if there is nothing to draw. */
    class Entry(val icon: Int, val advance: Float)

    private val entries = HashMap<Int, Entry>()

    fun get(codePoint: Int): Entry = entries.getOrPut(codePoint) {
        val glyph = font.draw(codePoint)
        Entry(glyph.image?.let(icons::add) ?: 0, glyph.advance)
    }
}

internal inline fun forEachCodePoint(text: String, action: (Int) -> Unit) {
    var i = 0
    while (i < text.length) {
        val high = text[i++]
        if (high.isHighSurrogate() && i < text.length && text[i].isLowSurrogate()) {
            action(0x10000 + ((high.code - 0xD800) shl 10) + (text[i++].code - 0xDC00))
        } else {
            action(high.code)
        }
    }
}
