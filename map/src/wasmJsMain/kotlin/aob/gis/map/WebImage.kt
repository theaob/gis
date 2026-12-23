@file:OptIn(kotlin.js.ExperimentalWasmJsInterop::class)

package aob.gis.map

/**
 * A picture that the browser has decoded.
 *
 * @param bitmap an `ImageBitmap` with premultiplied alpha.
 */
public class WebImage(internal val bitmap: JsAny) : RasterImage {
    override val width: Int = bitmapWidth(bitmap)
    override val height: Int = bitmapHeight(bitmap)
    override fun close(): Unit = closeBitmap(bitmap)
}

private fun bitmapWidth(bitmap: JsAny): Int = js("bitmap.width")
private fun bitmapHeight(bitmap: JsAny): Int = js("bitmap.height")
private fun closeBitmap(bitmap: JsAny): Unit = js("bitmap.close()")
