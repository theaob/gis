package aob.gis.map

/**
 * A picture that a [GraphicsDevice] can turn into a texture. Each platform has its own kind, so
 * that a picture decoded by the browser never has to pass through Kotlin.
 */
public interface RasterImage {
    public val width: Int
    public val height: Int

    /** Frees the memory, where the platform needs to be told. The picture can't be used after. */
    public fun close() {}
}

/**
 * A picture as plain pixels, row by row from the top left.
 *
 * @param pixels one int per pixel with the bytes red, green, blue and alpha, red in the lowest
 *   byte. Colours are premultiplied: they are already multiplied by alpha.
 */
public class PixelImage(
    override val width: Int,
    override val height: Int,
    public val pixels: IntArray,
) : RasterImage {
    init {
        require(pixels.size == width * height) { "$width x $height pixels need that many ints, not ${pixels.size}" }
    }
}
