package aob.gis.map

/** One value that the graphics card reads for every instance. */
public enum class Attribute(public val ints: Int) {
    /** Two whole numbers, `ivec2` in a shader. */
    INT2(2),

    /** One whole number, `int` in a shader. */
    INT1(1),

    /** Two floats, `vec2` in a shader. */
    FLOAT2(2),

    /** Four bytes from 0 to 255 that become 0 to 1, `vec4` in a shader. */
    COLOR(1),
}

/**
 * The few drawing commands the map needs. OpenGL 3.3 and WebGL 2 both offer them, so the renderer
 * and its shaders are shared, and a platform only adds this small class.
 *
 * Everything is drawn as instances of a four-corner strip. Attributes take shader locations in
 * the order given, from 0. Uniforms are named `ints` (`ivec4`), `floats` (`vec4` array) and
 * `image` (`sampler2D`).
 */
public interface GraphicsDevice {
    /**
     * Compiles a shader pair and returns its number. The device adds the `#version` line and the
     * precision statements. A `flat` value must be the same at all four corners. Compiling can go on in the background. An error may show only with the first drawing.
     *
     * @param blends true to mix colours with what is already drawn. The fragment shader then has to
     * multiply red, green and blue by alpha.
     */
    public fun createPipeline(
        vertexShader: String,
        fragmentShader: String,
        attributes: List<Attribute>,
        blends: Boolean = false,
    ): Int

    /** Creates an empty buffer of instances for [pipeline] and returns its number. */
    public fun createBuffer(pipeline: Int): Int

    /** Gives the buffer room for [size] ints. The old content is lost. */
    public fun resizeBuffer(buffer: Int, size: Int)

    /** Copies ints `from until to` of [data] to the same place in the buffer. */
    public fun writeBuffer(buffer: Int, data: IntArray, from: Int, to: Int)

    /**
     * Creates an empty texture and returns its number.
     *
     * @param mipmaps also keeps smaller copies, for a texture that is drawn smaller than it is.
     */
    public fun createTexture(mipmaps: Boolean = false): Int

    /** Gives the texture this size. The old content is lost. */
    public fun resizeTexture(texture: Int, width: Int, height: Int)

    /**
     * Copies pixels into a part of the texture. Each pixel has red first in memory, then green,
     * blue and alpha, and its colour is multiplied by its alpha.
     *
     * @param pixels rows without gaps, starting at index [from].
     */
    public fun writeTexture(texture: Int, x: Int, y: Int, width: Int, height: Int, pixels: IntArray, from: Int = 0)

    /**
     * Replaces the texture with a picture, whose size may differ from the last one. A device that
     * has its own kind of [RasterImage] overrides this.
     */
    public fun writeTexture(texture: Int, image: RasterImage) {
        require(image is PixelImage) { "This device draws PixelImage only" }
        resizeTexture(texture, image.width, image.height)
        writeTexture(texture, 0, 0, image.width, image.height, image.pixels)
    }

    /** Uses the texture for the following [draw] calls. */
    public fun bindTexture(texture: Int)

    /** Starts a frame of this many pixels, filled with one colour. */
    public fun beginFrame(width: Int, height: Int, rgb: Int)

    /**
     * Sends the following [draw] calls to a picture of its own instead of the screen. It is as large as the
     * frame, clear at first, and has edges as smooth as those of the screen. The next [endGroup] ends it.
     */
    public fun beginGroup()

    /** Goes back to the screen, and returns the texture with the picture. The next [beginGroup] uses it again. */
    public fun endGroup(): Int

    /**
     * Draws the first [instances] of a buffer with these uniform values.
     *
     * @param floats values for the `vec4` array, 12 or 36 of them. The array in the shader can be shorter,
     *   and does not get the rest.
     */
    public fun draw(pipeline: Int, buffer: Int, instances: Int, ints: IntArray, floats: FloatArray)
}
