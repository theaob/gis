@file:OptIn(kotlin.js.ExperimentalWasmJsInterop::class)

package aob.gis.map

import kotlin.math.ceil

/**
 * Letters drawn by the browser.
 *
 * @param family fonts in the way that CSS lists them.
 * @param sizePixels size in pixels of the canvas, so multiply it by `devicePixelRatio`.
 */
public class CanvasLabelFont(
    private val family: String = "system-ui, sans-serif",
    private val sizePixels: Float,
    private val bold: Boolean = false,
) : LabelFont {
    override val lineHeight: Float = ceil(sizePixels * 1.25f)
    override val ascent: Float = ceil(sizePixels * 0.95f)

    override fun draw(codePoint: Int): Glyph {
        val text = if (codePoint < 0x10000) {
            codePoint.toChar().toString()
        } else {
            charArrayOf(
                (0xD800 + ((codePoint - 0x10000) shr 10)).toChar(),
                (0xDC00 + ((codePoint - 0x10000) and 0x3FF)).toChar(),
            ).concatToString()
        }
        val picture = drawText(text, "${if (bold) "bold " else ""}${sizePixels}px $family")
        val advance = textAdvance(picture).toFloat()
        if (pictureWidth(picture) == 0) return Glyph(null, advance)
        return Glyph(readPicture(picture, textLeft(picture).toFloat(), textTop(picture).toFloat()), advance)
    }
}

/** Copies a JavaScript `{ width, height, data }` into an icon. `data` is an `Int32Array` of canvas pixels. */
public fun readPicture(picture: JsAny, centerX: Float, centerY: Float): IconImage {
    val width = pictureWidth(picture)
    val pixels = IntArray(width * pictureHeight(picture))
    for (i in pixels.indices) {
        val rgba = pixelAt(picture, i)
        pixels[i] = (rgba and 0xFF00FF00.toInt()) or (rgba and 0xFF shl 16) or (rgba shr 16 and 0xFF)
    }
    return IconImage(width, pixels.size / width, pixels, centerX, centerY)
}

private fun drawText(text: String, font: String): JsAny = js(
    """{
    const canvas = document.createElement("canvas");
    const context = canvas.getContext("2d", { willReadFrequently: true });
    context.font = font;
    const size = context.measureText(text);
    const left = Math.ceil(size.actualBoundingBoxLeft) + 1, top = Math.ceil(size.actualBoundingBoxAscent) + 1;
    const width = left + Math.ceil(size.actualBoundingBoxRight) + 1;
    const height = top + Math.ceil(size.actualBoundingBoxDescent) + 1;
    const empty = size.actualBoundingBoxRight + size.actualBoundingBoxLeft <= 0 || text.trim() === "";
    if (empty) return { width: 0, height: 0, advance: size.width };
    canvas.width = width;
    canvas.height = height;
    context.font = font;
    context.fillStyle = "white";
    context.fillText(text, left, top);
    const data = new Int32Array(context.getImageData(0, 0, width, height).data.buffer);
    return { width, height, data, left, top, advance: size.width };
}""",
)

private fun textAdvance(picture: JsAny): Double = js("picture.advance")
private fun textLeft(picture: JsAny): Double = js("picture.left")
private fun textTop(picture: JsAny): Double = js("picture.top")
private fun pictureWidth(picture: JsAny): Int = js("picture.width")
private fun pictureHeight(picture: JsAny): Int = js("picture.height")
private fun pixelAt(picture: JsAny, index: Int): Int = js("picture.data[index]")
